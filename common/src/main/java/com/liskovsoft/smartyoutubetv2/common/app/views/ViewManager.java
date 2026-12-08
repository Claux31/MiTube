package com.liskovsoft.smartyoutubetv2.common.app.views;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.app.Fragment;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;

import androidx.annotation.NonNull;
import androidx.lifecycle.Lifecycle;

import com.liskovsoft.sharedutils.helpers.FileHelpers;
import com.liskovsoft.sharedutils.helpers.Helpers;
import com.liskovsoft.sharedutils.helpers.MessageHelpers;
import com.liskovsoft.sharedutils.locale.LocaleUpdater;
import com.liskovsoft.sharedutils.misc.WeakHashSet;
import com.liskovsoft.sharedutils.mylogger.Log;
import com.liskovsoft.sharedutils.rx.RxHelper;
import com.liskovsoft.smartyoutubetv2.common.app.presenters.AppDialogPresenter;
import com.liskovsoft.smartyoutubetv2.common.app.presenters.BrowsePresenter;
import com.liskovsoft.smartyoutubetv2.common.app.presenters.ChannelPresenter;
import com.liskovsoft.smartyoutubetv2.common.app.presenters.ChannelUploadsPresenter;
import com.liskovsoft.smartyoutubetv2.common.app.presenters.PlaybackPresenter;
import com.liskovsoft.smartyoutubetv2.common.app.presenters.SearchPresenter;
import com.liskovsoft.smartyoutubetv2.common.app.presenters.SplashPresenter;
import com.liskovsoft.smartyoutubetv2.common.app.presenters.base.BasePresenter;
import com.liskovsoft.smartyoutubetv2.common.app.presenters.dialogs.AppUpdatePresenter;
import com.liskovsoft.smartyoutubetv2.common.misc.MotherActivity;
import com.liskovsoft.smartyoutubetv2.common.utils.Utils;
import com.liskovsoft.youtubeapi.service.YouTubeServiceManager;

import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.Stack;

public class ViewManager {
    private static final String TAG = ViewManager.class.getSimpleName();
    @SuppressLint("StaticFieldLeak")
    private static ViewManager sInstance;
    private final Context mContext;
    private final Map<Class<?>, Class<? extends Activity>> mViewMapping;
    private final Map<Class<? extends Activity>, Class<? extends Activity>> mParentMapping;
    private final Stack<Class<? extends Activity>> mActivityStack;
    private Class<? extends Activity> mRootActivity;
    private Class<? extends Activity> mDefaultTop;
    private long mPrevThrottleTimeMS;
    private boolean mIsMoveToBackEnabled;
    private boolean mIsFinished;
    private boolean mIsPlayerOnlyModeEnabled;
    private long mPendingActivityMs;
    private Class<?> mPendingActivityClass;
    private WeakHashSet<Runnable> mOnFinish;
    // Banderas extra por pantalla (opcional). El móvil las usa para que sus pantallas compartan un solo task sin duplicarse
    private final Map<Class<? extends Activity>, Integer> mLaunchFlags = new HashMap<>();
    /** Extra del Intent a la Activity anfitriona: nombre de la vista capa que debe mostrarse (ver registerOverlay). */
    public static final String EXTRA_SHOW_OVERLAY = "com.liskovsoft.smartyoutubetv2.SHOW_OVERLAY";
    // Vistas «capa»: viven como Fragment dentro de una Activity anfitriona en vez de ser una Activity propia (móvil: el reproductor).
    // Van aparte de mViewMapping para que getView(activity) siga devolviendo la vista normal de la anfitriona
    private final Map<Class<?>, Class<? extends Activity>> mOverlayHosts = new HashMap<>();
    // Con orden de aparición: la última capa mostrada es la de arriba (reproductor sobre lista)
    private final Set<Class<?>> mOverlayShown = new LinkedHashSet<>();

    private ViewManager(Context context) {
        mContext = context;
        mViewMapping = new HashMap<>();
        mParentMapping = new HashMap<>();
        mActivityStack = new Stack<>();
    }

    public static ViewManager instance(Context context) {
        if (sInstance == null) {
            sInstance = new ViewManager(context.getApplicationContext());
        }

        return sInstance;
    }

    public void register(Class<?> viewClass, Class<? extends Activity> activityClass) {
        register(viewClass, activityClass, null);
    }

    public void register(Class<?> viewClass, Class<? extends Activity> activityClass, Class<? extends Activity> parentActivityClass) {
        mViewMapping.put(viewClass, activityClass);

        if (parentActivityClass != null) {
            mParentMapping.put(activityClass, parentActivityClass);
        }
    }

    /**
     * Registra una vista que no es una Activity sino una capa (Fragment) dentro de {@code hostActivity}.
     * startView() abre la anfitriona con {@link #EXTRA_SHOW_OVERLAY} y ella muestra la capa; la anfitriona avisa con
     * {@link #setOverlayShown}. TV no la usa.
     */
    public void registerOverlay(Class<?> viewClass, Class<? extends Activity> hostActivity) {
        mOverlayHosts.put(viewClass, hostActivity);
    }

    /** La anfitriona avisa si la capa está visible (true al mostrarse, false al ocultarse o cerrarse). */
    public void setOverlayShown(Class<?> viewClass, boolean shown) {
        if (shown) {
            mOverlayShown.remove(viewClass); // se vuelve a insertar al final: pasa a ser la de más arriba
            mOverlayShown.add(viewClass);
        } else {
            mOverlayShown.remove(viewClass);
        }
    }

    public boolean isOverlayShown(Class<?> viewClass) {
        return mOverlayShown.contains(viewClass);
    }

    /** Activity que ocupa el tope de la pila (null si está vacía). */
    public Class<? extends Activity> getTopActivityClass() {
        return getTopActivity();
    }

    /**
     * Banderas de Intent que se suman al abrir esa pantalla (startView y startParentView). TV no las usa: sus pantallas
     * son singleInstance y ya se reutilizan solas.
     */
    public void setLaunchFlags(Class<? extends Activity> activityClass, int flags) {
        mLaunchFlags.put(activityClass, flags);
    }

    private int getLaunchFlags(Class<?> activityClass) {
        Integer flags = mLaunchFlags.get(activityClass);

        return flags != null ? flags : 0;
    }

    public void unregister(Class<?> viewClass) {
        mViewMapping.remove(viewClass);
    }

    public Class<? extends Activity> getActivity(Class<?> viewClass) {
        Class<? extends Activity> activity = mViewMapping.get(viewClass);

        return activity != null ? activity : mOverlayHosts.get(viewClass);
    }
    
    public Class<?> getView(Class<? extends Activity> activityClass) {
        return Helpers.getKey(mViewMapping, activityClass);
    }

    public Class<? extends Activity> getRootActivity() {
        return mRootActivity;
    }

    /**
     * Use carefully<br/>
     * On running activity, this method invokes standard activity lifecycle: pause, resume etc...
     */
    public void startView(Class<?> viewClass) {
        startView(viewClass, false);
    }

    /**
     * Use carefully<br/>
     * On running activity, this method invokes standard activity lifecycle: pause, resume etc...
     */
    public void startView(Class<?> viewClass, boolean forceStart) {
        // Skip starting activity twice to get rid of pausing/resuming activity cycle
        if (Utils.isAppInForegroundFixed() && getTopView() == viewClass) {
            return;
        }

        mIsMoveToBackEnabled = false; // Essential part or new view will be pause immediately

        //if (!forceStart && doThrottle()) {
        //    Log.d(TAG, "Too many events. Skipping startView...");
        //    return;
        //}

        Class<? extends Activity> overlayHost = mOverlayHosts.get(viewClass);

        if (overlayHost != null) {
            startOverlay(viewClass, overlayHost);
            return;
        }

        Class<?> activityClass = mViewMapping.get(viewClass);

        if (activityClass != null) {
            startActivity(activityClass);
        } else {
            Log.e(TAG, "Activity not registered for view " + viewClass.getSimpleName());
        }
    }

    /**
     * Abre la anfitriona (o la trae al frente) con el extra que le pide mostrar la capa. SINGLE_TOP asegura onNewIntent
     * cuando ya está arriba; sin él una anfitriona viva no se enteraría.
     */
    private void startOverlay(Class<?> viewClass, Class<? extends Activity> hostActivity) {
        Log.d(TAG, "Launching overlay " + viewClass.getSimpleName() + " in " + hostActivity.getSimpleName());

        mPendingActivityMs = System.currentTimeMillis();
        mPendingActivityClass = hostActivity;

        Intent intent = new Intent(mContext, hostActivity);
        intent.putExtra(EXTRA_SHOW_OVERLAY, viewClass.getName());
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP | getLaunchFlags(hostActivity));

        safeStartActivity(mContext, intent);
    }

    public void startParentView(Activity activity) {
        if (activity.getIntent() != null) {
            removeTopActivity();

            Class<?> parentActivity = getTopActivity();

            if (parentActivity == null && !isPlayerOnlyModeEnabled()) {
                parentActivity = getDefaultParent(activity);
            }

            if (parentActivity == null || isPlayerOnlyModeEnabled()) {
                Log.d(TAG, "Parent activity name doesn't stored in registry. Exiting to Home...");

                mIsMoveToBackEnabled = true;

                if (isPlayerOnlyModeEnabled()) {
                    safeMoveTaskToBack(activity);
                }
            } else {
                try {
                    Log.d(TAG, "Launching parent activity: " + parentActivity.getSimpleName());
                    Intent intent = new Intent(activity, parentActivity);
                    intent.addFlags(getLaunchFlags(parentActivity));

                    safeStartActivity(activity, intent);
                } catch (ActivityNotFoundException e) {
                    e.printStackTrace();
                    Log.e(TAG, "Parent activity not found.");
                }
            }
        }
    }

    public boolean hasParentView(Activity activity) {
        return mActivityStack.size() > 1 || getDefaultParent(activity) != null;
    }

    public void startDefaultView() {
        mIsMoveToBackEnabled = false;
        mIsPlayerOnlyModeEnabled = false;

        Class<?> lastActivity;

        // Check that PIP window isn't closed by the user
        if (mDefaultTop != null && PlaybackPresenter.instance(mContext).isRunningInBackground()) {
            lastActivity = mDefaultTop;
        } else if (!mActivityStack.isEmpty()) {
            lastActivity = mActivityStack.peek();
        } else {
            lastActivity = mRootActivity;
        }

        Log.d(TAG, "Launching default activity: " + lastActivity.getSimpleName());

        startActivity(lastActivity);
    }

    private void startActivity(Class<?> activityClass) {
        Log.d(TAG, "Launching activity: " + activityClass.getSimpleName());

        mPendingActivityMs = System.currentTimeMillis();
        mPendingActivityClass = activityClass;

        Intent intent = new Intent(mContext, activityClass);

        // Fix: Calling startActivity() from outside of an Activity  context requires the FLAG_ACTIVITY_NEW_TASK flag
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | getLaunchFlags(activityClass));

        safeStartActivity(mContext, intent);
    }

    private boolean doThrottle() {
        long currentTimeMS = System.currentTimeMillis();
        boolean skipEvent = currentTimeMS - mPrevThrottleTimeMS < 1_000;

        mPrevThrottleTimeMS = currentTimeMS;

        return skipEvent;
    }

    public void addTop(Activity activity) {
        if (checkMoveViewsToBack(activity)) {
            // NOTE: Unknown purpose of commented code!

            // Maybe finish whole app?
            // Move task to back is active.
            // So finishing the activity only.
            //((MotherActivity) activity).finishReally();
            return;
        }

        Class<? extends Activity> activityClass = activity.getClass();

        // Open from phone's history fix. Not parent? Make the root then.
        if (mParentMapping.get(activityClass) == null) {
            mActivityStack.clear();
        }

        // reorder activity
        mActivityStack.remove(activityClass);
        mActivityStack.push(activityClass);
    }

    private void removeTopActivity() {
        if (!mActivityStack.isEmpty()) {
            mActivityStack.pop();
        }
    }

    private Class<? extends Activity> getTopActivity() {
        Class<? extends Activity> result = null;

        if (!mActivityStack.isEmpty()) {
            result = mActivityStack.peek();
        }

        return result;
    }

    public void setRoot(@NonNull Class<? extends Activity> rootActivity) {
        mRootActivity = rootActivity;
    }

    private Class<?> getDefaultParent(Activity activity) {
        Class<?> parentActivity = null;

        for (Class<?> activityClass : mParentMapping.keySet()) {
            if (activityClass.isInstance(activity)) {
                parentActivity = mParentMapping.get(activityClass);
            }
        }

        return parentActivity;
    }

    public void blockTop(Activity activity) {
        mDefaultTop = activity == null ? null : activity.getClass();
    }

    public Class<? extends Activity> getBlockedTop() {
        return mDefaultTop;
    }

    public void removeTop(Activity activity) {
        mActivityStack.remove(activity.getClass());
    }

    private boolean checkMoveViewsToBack(Activity activity) {
        if (mIsMoveToBackEnabled) {
            safeMoveTaskToBack(activity);

            return true;
        }

        return false;
    }

    public void enablePlayerOnlyMode(boolean enable) {
        // Ensure that we're not opening tube link from description dialog
        if (enable && AppDialogPresenter.instance(mContext).isDialogShown()) {
            return;
        }

        mIsPlayerOnlyModeEnabled = enable;
    }

    public boolean isPlayerOnlyModeEnabled() {
        //return mIsPlayerOnlyModeEnabled && PlaybackPresenter.instance(mContext).getBackgroundMode() != PlayerEngine.BACKGROUND_MODE_PIP;
        return mIsPlayerOnlyModeEnabled && !PlaybackPresenter.instance(mContext).isInPipMode();
    }

    public void clearCaches() {
        YouTubeServiceManager.instance().invalidateCache();
        // Note, also deletes cached flags (internal cache)
        // Note, deletes cached apks (external cache)
        FileHelpers.deleteCache(mContext);
        LocaleUpdater.clearCache();
    }

    /**
     * Finishes the app without killing it (by moves tasks to back).<br/>
     * The app continue to run in the background.
     * @param activity this activity
     */
    public void properlyFinishTheApp(Context activity) {
        if (activity instanceof MotherActivity) {
            Log.d(TAG, "Trying finish the app...");
            mIsMoveToBackEnabled = true; // close all activities below current one
            mIsFinished = true;

            mActivityStack.clear();

            ((MotherActivity) activity).finishReally();

            PlaybackPresenter.instance(activity).forceFinish();

            // NOTE: The device may hung (SecurityException: requires android.permission.BIND_ACCESSIBILITY_SERVICE)
            //exitToHomeScreen(); // fix open another app from the history stack

            // Fix: can't start finished app activity from history.
            // Do reset state because the app should continue to run in the background.
            // NOTE: Don't rely on MotherActivity.onDestroy() because activity can be killed silently.
            RxHelper.runAsync(() -> {
                clearCaches();
                SplashPresenter.unhold();
                BrowsePresenter.unhold();
                AppUpdatePresenter.unhold();
                MotherActivity.invalidate();
                runOnFinish();
                mIsMoveToBackEnabled = false;
            }, 1_000);
        }
    }

    /**
     * SecurityException: requires android.permission.BIND_ACCESSIBILITY_SERVICE
     */
    private void exitToHomeScreen() {
        Intent intent = new Intent(Intent.ACTION_MAIN);
        intent.addCategory(Intent.CATEGORY_HOME);
        intent.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        safeStartActivity(mContext, intent);
    }

    public Class<?> getTopView() {
        Class<? extends Activity> topActivity = getTopActivity();

        if (topActivity == null) {
            return null;
        }

        // Capa visible sobre la anfitriona que está arriba: manda la capa, no la vista normal de la Activity
        // Si hay varias en la misma anfitriona, gana la mostrada más recientemente
        Class<?> topOverlay = null;
        for (Class<?> shown : mOverlayShown) {
            if (mOverlayHosts.get(shown) == topActivity) {
                topOverlay = shown;
            }
        }
        if (topOverlay != null) {
            return topOverlay;
        }

        for (Map.Entry<Class<?>, Class<? extends Activity>> entry: mViewMapping.entrySet()) {
            if (entry.getValue() == topActivity) {
                return entry.getKey();
            }
        }

        return null;
    }

    /**
     * Fix: java.lang.NullPointerException Attempt to read from field<br/>
     * 'com.android.server.am.TaskRecord com.android.server.am.ActivityRecord.task'<br/>
     * on a null object reference<br/>
     * <br/>
     * Fix: java.lang.IllegalArgumentException<br/>
     * View=android.widget.TextView not attached to window manager
     */
    private void safeMoveTaskToBack(Activity activity) {
        try {
            activity.moveTaskToBack(true);
        } catch (NullPointerException | IllegalArgumentException | IllegalStateException e) {
            // Pinned stack isn't top stack (IllegalStateException)
            Log.e(TAG, "Error when moving task to back: %s", e.getMessage());
        }
    }

    /**
     * Small delay to fix PIP transition bug (UI become unresponsive)
     */
    private void safeStartActivity(Context context, Intent intent) {
        mIsFinished = false;

        if (PlaybackPresenter.instance(mContext).isEngineBlocked()) { // Android 14 no-pip fix???
            Utils.postDelayed(() -> safeStartActivityInt(context, intent), 0); // 50 ms old val
        } else {
            safeStartActivityInt(context, intent);
        }
    }

    /**
     * Fix: java.lang.IllegalArgumentException<br/>
     * View=android.widget.TextView not attached to window manager
     */
    private void safeStartActivityInt(Context context, Intent intent) {
        try {
            context.startActivity(intent);
        } catch (IllegalArgumentException | ActivityNotFoundException | IndexOutOfBoundsException | NullPointerException | SecurityException e) {
            // NPE: Attempt to write to field 'boolean com.android.server.am.ActivityStack.mConfigWillChange' on a null object reference
            Log.e(TAG, "Error when starting activity: %s", e.getMessage());
            MessageHelpers.showLongMessage(context, e.getLocalizedMessage());
        }
    }

    public boolean isFinished() {
        return mIsFinished;
    }

    //public void enableMoveToBack(boolean enable) {
    //    mIsMoveToBackEnabled = enable;
    //}

    public boolean isNewViewPending() {
        return System.currentTimeMillis() - mPendingActivityMs < 1_000;
    }

    public boolean isViewPending(Class<?> viewClass) {
        return isNewViewPending() && getActivity(viewClass) == mPendingActivityClass;
    }

    public void refreshCurrentView() {
        Class<?> topView = getTopView();
        if (topView == BrowseView.class) {
            BrowsePresenter.instance(mContext).refresh();
        } else if (topView == ChannelUploadsView.class) {
            ChannelUploadsPresenter.instance(mContext).refresh();
        }
    }

    public boolean isVisible(Object view) {
        if (view instanceof Fragment) {
            return ((Fragment) view).isVisible();
        }

        if (view instanceof androidx.fragment.app.Fragment) {
            // Proper way to check the visibility
            return ((androidx.fragment.app.Fragment) view).getLifecycle().getCurrentState().isAtLeast(Lifecycle.State.STARTED);
        }

        return false;
    }

    public boolean isTopViewVisible() {
        BasePresenter<?> presenter = getTopPresenter();

        return presenter != null && isVisible(presenter.getView());
    }

    public static MotherActivity getMotherActivity(Object view) {
        MotherActivity motherActivity = null;

        if (view instanceof Fragment && ((Fragment) view).getActivity() instanceof MotherActivity) {
            motherActivity = ((MotherActivity) ((Fragment) view).getActivity());
        }

        if (view instanceof androidx.fragment.app.Fragment && ((androidx.fragment.app.Fragment) view).getActivity() instanceof MotherActivity) {
            motherActivity = ((MotherActivity) ((androidx.fragment.app.Fragment) view).getActivity());
        }

        return motherActivity;
    }

    public boolean isPlayerInForeground() {
        return Utils.isAppInForegroundFixed() && getTopView() == PlaybackView.class;
    }

    public void moveAppToForeground() {
        if (!Utils.isAppInForegroundFixed()) {
            startView(SplashView.class);
        }
    }

    public void movePlayerToForeground() {
        Utils.turnScreenOn(mContext);

        if (!isPlayerInForeground()) {
            startView(PlaybackView.class);
        }
    }

    public BasePresenter<?> getTopPresenter() {
        Class<?> topView = getTopView();

        if (topView == BrowseView.class) {
            return BrowsePresenter.instance(mContext);
        } else if (topView == SearchView.class) {
            return SearchPresenter.instance(mContext);
        } else if (topView == ChannelView.class) {
            return ChannelPresenter.instance(mContext);
        } else if (topView == ChannelUploadsView.class) {
            return ChannelUploadsPresenter.instance(mContext);
        } else if (topView == PlaybackView.class) {
            return PlaybackPresenter.instance(mContext);
        }

        return null;
    }

    public void cancelOnFinish() {
        if (mOnFinish != null) {
            mOnFinish.clear();
        }
    }

    public void addOnFinish(Runnable onFinish) {
        if (mOnFinish == null) {
            mOnFinish = new WeakHashSet<>();
        }

        mOnFinish.add(onFinish);
    }

    private void runOnFinish() {
        if (mOnFinish == null) {
            return;
        }

        mOnFinish.forEach(Runnable::run);
    }
}
