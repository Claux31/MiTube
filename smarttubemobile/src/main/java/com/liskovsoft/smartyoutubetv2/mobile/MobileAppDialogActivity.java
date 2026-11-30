package com.liskovsoft.smartyoutubetv2.mobile;

import android.os.Bundle;
import android.text.TextUtils;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.CompoundButton;
import android.widget.LinearLayout;
import android.widget.RadioButton;
import android.widget.ScrollView;
import android.widget.TextView;

import com.liskovsoft.sharedutils.mylogger.Log;
import com.liskovsoft.smartyoutubetv2.common.app.models.playback.ui.OptionCategory;
import com.liskovsoft.smartyoutubetv2.common.app.models.playback.ui.OptionItem;
import com.liskovsoft.smartyoutubetv2.common.app.presenters.AppDialogPresenter;
import com.liskovsoft.smartyoutubetv2.common.app.views.AppDialogView;
import com.liskovsoft.smartyoutubetv2.common.misc.MotherActivity;

import java.util.ArrayList;
import java.util.List;

/**
 * Vista móvil de AppDialogView (selector de cuentas y otros diálogos de opciones). Equivale a
 * AppDialogActivity + AppDialogFragment (TV), sin Leanback: una Activity con tema de diálogo y una lista simple.<br/>
 * Soporta categorías de tipo radio, casillas, interruptor, botón, lista de textos y texto largo.
 * Chat y comentarios no se soportan aún: se omiten con una línea en el log.
 */
public class MobileAppDialogActivity extends MotherActivity implements AppDialogView {
    private static final String TAG = MobileAppDialogActivity.class.getSimpleName();
    private AppDialogPresenter mPresenter;
    private TextView mTitleView;
    private LinearLayout mContent;
    private boolean mIsPaused;
    private boolean mIsTransparent;
    private boolean mIsOverlay;
    private boolean mIsFinished;
    private int mId;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        setContentView(buildLayout());

        // Igual que TV: setView en onCreate y onViewInitialized cuando la vista ya está armada
        mPresenter = AppDialogPresenter.instance(this);
        mPresenter.setView(this);
        mPresenter.onViewInitialized();
    }

    @Override
    protected void onPause() {
        super.onPause();
        mIsPaused = true;
    }

    @Override
    protected void onResume() {
        super.onResume();
        mIsPaused = false;
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();

        if (mPresenter != null && mPresenter.getView() == this) {
            mPresenter.onViewDestroyed();
        }
    }

    /**
     * MotherActivity fuerza aquí el tema de color de TV. En móvil no se usa.
     */
    @Override
    protected void initTheme() {
        // NOP
    }

    @Override
    public void finish() {
        // Igual que TV: avisar al presenter (ejecuta los onFinish pendientes) y destruir el diálogo
        if (!mIsFinished) {
            mIsFinished = true;

            if (mPresenter != null) {
                mPresenter.onFinish();
            }
        }

        finishReally();
    }

    private View buildLayout() {
        int pad = dp(20);

        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(false);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(pad, pad, pad, pad);
        scroll.addView(root, new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        mTitleView = new TextView(this);
        mTitleView.setTextAppearance(this, R.style.TextAppearance_Mobile_Headline);
        mTitleView.setPadding(0, 0, 0, dp(8));
        mTitleView.setVisibility(View.GONE);
        root.addView(mTitleView);

        mContent = new LinearLayout(this);
        mContent.setOrientation(LinearLayout.VERTICAL);
        root.addView(mContent);

        Button close = new Button(this);
        close.setText(R.string.mobile_dialog_close);
        close.setOnClickListener(v -> finish());
        LinearLayout.LayoutParams closeParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        closeParams.topMargin = dp(12);
        root.addView(close, closeParams);

        return scroll;
    }

    @Override
    public void show(List<OptionCategory> categories, CharSequence title, boolean isExpandable, boolean isTransparent, boolean isOverlay, int id) {
        mIsTransparent = isTransparent;
        mIsOverlay = isOverlay;
        mId = id;

        // Puede llamarse desde otro hilo, o cuando el diálogo ya está abierto (diálogo anidado): se reconstruye todo
        runOnUiThread(() -> render(categories, title));
    }

    private void render(List<OptionCategory> categories, CharSequence title) {
        if (mContent == null) {
            return;
        }

        mContent.removeAllViews();

        // Con una sola categoría y sin título propio, su nombre hace de título del diálogo
        boolean single = categories != null && categories.size() == 1;
        CharSequence dialogTitle = !TextUtils.isEmpty(title) ? title : (single ? categories.get(0).title : null);

        mTitleView.setText(dialogTitle);
        mTitleView.setVisibility(TextUtils.isEmpty(dialogTitle) ? View.GONE : View.VISIBLE);

        if (categories == null) {
            return;
        }

        for (OptionCategory category : categories) {
            addCategory(category, single && TextUtils.isEmpty(title));
        }
    }

    private void addCategory(OptionCategory category, boolean titleAlreadyShown) {
        if (category == null || category.options == null) {
            return;
        }

        if (category.type == OptionCategory.TYPE_CHAT || category.type == OptionCategory.TYPE_COMMENTS) {
            Log.e(TAG, "Tipo de categoría no soportado en móvil: %d", category.type);
            return;
        }

        if (!titleAlreadyShown && !TextUtils.isEmpty(category.title)) {
            TextView header = new TextView(this);
            header.setText(category.title);
            header.setTextAppearance(this, R.style.TextAppearance_Mobile_Caption);
            header.setPadding(0, dp(12), 0, dp(4));
            mContent.addView(header);
        }

        switch (category.type) {
            case OptionCategory.TYPE_RADIO_LIST:
                addRadioList(category);
                break;
            case OptionCategory.TYPE_CHECKBOX_LIST:
            case OptionCategory.TYPE_SINGLE_SWITCH:
                for (OptionItem item : category.options) {
                    addCheckItem(item);
                }
                break;
            case OptionCategory.TYPE_SINGLE_BUTTON:
                for (OptionItem item : category.options) {
                    addButtonItem(item);
                }
                break;
            case OptionCategory.TYPE_STRING_LIST:
            case OptionCategory.TYPE_LONG_TEXT:
                for (OptionItem item : category.options) {
                    addTextItem(item);
                }
                break;
            default:
                Log.e(TAG, "Tipo de categoría desconocido: %d", category.type);
        }
    }

    private void addRadioList(OptionCategory category) {
        List<RadioButton> buttons = new ArrayList<>();

        for (OptionItem item : category.options) {
            RadioButton radio = new RadioButton(this);
            radio.setText(withDescription(item));
            radio.setChecked(item.isSelected());
            radio.setMinHeight(dp(48));
            radio.setOnClickListener(v -> {
                // Como en TV: el elegido recibe onSelect(true); el callback puede cerrar el diálogo
                item.onSelect(true);

                if (!mIsFinished) {
                    for (RadioButton other : buttons) {
                        other.setChecked(other == radio);
                    }
                }
            });
            buttons.add(radio);
            mContent.addView(radio);
        }
    }

    private void addCheckItem(OptionItem item) {
        CheckBox check = new CheckBox(this);
        check.setText(withDescription(item));
        check.setChecked(item.isSelected());
        check.setMinHeight(dp(48));
        check.setOnCheckedChangeListener((CompoundButton button, boolean isChecked) -> {
            // Como en TV: los radio asociados se apagan al marcar este
            if (isChecked) {
                OptionItem[] radioItems = item.getRadio();

                if (radioItems != null) {
                    for (OptionItem radioItem : radioItems) {
                        radioItem.onSelect(false);
                    }
                }
            }

            item.onSelect(isChecked);
        });
        mContent.addView(check);
    }

    private void addButtonItem(OptionItem item) {
        Button button = new Button(this);
        button.setText(item.getTitle());
        button.setOnClickListener(v -> item.onSelect(true));
        mContent.addView(button);
    }

    private void addTextItem(OptionItem item) {
        TextView text = new TextView(this);
        text.setText(withDescription(item));
        text.setTextAppearance(this, R.style.TextAppearance_Mobile_Body);
        text.setMinHeight(dp(48));
        text.setPadding(0, dp(8), 0, dp(8));
        mContent.addView(text);
    }

    private static CharSequence withDescription(OptionItem item) {
        CharSequence title = item.getTitle();
        CharSequence description = item.getDescription();

        return TextUtils.isEmpty(description) ? title : TextUtils.concat(title, "\n", description);
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    @Override
    public void goBack() {
        finish();
    }

    @Override
    public void clearBackstack() {
        // NOP: no hay pila de categorías, la lista es plana
    }

    @Override
    public boolean canGoBack() {
        return false;
    }

    @Override
    public boolean isShown() {
        return !mIsPaused && !isFinishing();
    }

    @Override
    public boolean isTransparent() {
        return mIsTransparent;
    }

    @Override
    public boolean isOverlay() {
        return mIsOverlay;
    }

    @Override
    public boolean isPaused() {
        return mIsPaused;
    }

    @Override
    public int getViewId() {
        return mId;
    }
}
