package com.liskovsoft.smartyoutubetv2.mobile;

import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.util.TypedValue;
import android.view.Gravity;
import android.text.TextUtils;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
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

    private static final int COLOR_SHEET = 0xFF212121;
    private static final int COLOR_TEXT = 0xFFF1F1F1;
    private static final int COLOR_TEXT_DIM = 0xFFAAAAAA;
    private static final int COLOR_ACCENT = 0xFF3EA6FF;

    /**
     * Hoja oscura anclada abajo con esquinas superiores redondeadas; el resto de la pantalla queda atenuado
     * (tema translúcido) y tocarlo cierra el diálogo.
     */
    private View buildLayout() {
        FrameLayout outer = new FrameLayout(this);
        outer.setOnClickListener(v -> finish());

        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(false);
        float r = dp(12);
        GradientDrawable sheet = new GradientDrawable();
        sheet.setColor(COLOR_SHEET);
        sheet.setCornerRadii(new float[]{r, r, r, r, 0, 0, 0, 0});
        scroll.setBackground(sheet);
        // Para que tocar la hoja no cierre el diálogo
        scroll.setOnClickListener(v -> { });
        FrameLayout.LayoutParams sp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM);
        outer.addView(scroll, sp);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(0, dp(8), 0, dp(8));
        scroll.addView(root, new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        mTitleView = new TextView(this);
        mTitleView.setTextColor(COLOR_TEXT);
        mTitleView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        mTitleView.setTypeface(Typeface.DEFAULT_BOLD);
        mTitleView.setPadding(dp(24), dp(12), dp(24), dp(12));
        mTitleView.setVisibility(View.GONE);
        root.addView(mTitleView);

        mContent = new LinearLayout(this);
        mContent.setOrientation(LinearLayout.VERTICAL);
        root.addView(mContent);

        root.addView(divider());
        TextView close = new TextView(this);
        close.setText(R.string.mobile_dialog_close);
        styleItem(close);
        close.setGravity(Gravity.CENTER_VERTICAL);
        close.setOnClickListener(v -> finish());
        root.addView(close, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        return outer;
    }

    private View divider() {
        View v = new View(this);
        v.setBackgroundColor(0x1FFFFFFF);
        v.setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, dp(1) / 2)));
        return v;
    }

    /** Estilo común de fila: 48dp mínimo, texto claro 15sp, padding lateral 24dp y ripple. */
    private void styleItem(TextView t) {
        t.setTextColor(COLOR_TEXT);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        t.setMinHeight(dp(48));
        t.setPadding(dp(24), dp(8), dp(24), dp(8));
        t.setGravity(Gravity.CENTER_VERTICAL);
        TypedValue tv = new TypedValue();
        if (getTheme().resolveAttribute(android.R.attr.selectableItemBackground, tv, true)) {
            t.setBackgroundResource(tv.resourceId);
        }
        if (t instanceof CompoundButton) {
            // Casilla/radio visibles en oscuro: acento azul marcado, gris claro sin marcar
            ColorStateList tint = new ColorStateList(
                    new int[][]{{android.R.attr.state_checked}, {}},
                    new int[]{COLOR_ACCENT, COLOR_TEXT_DIM});
            ((CompoundButton) t).setButtonTintList(tint);
        }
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
            header.setTextColor(COLOR_TEXT_DIM);
            header.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
            header.setPadding(dp(24), dp(12), dp(24), dp(4));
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
                    addTextItem(item, category.type == OptionCategory.TYPE_STRING_LIST);
                }
                break;
            default:
                Log.e(TAG, "Tipo de categoría desconocido: %d", category.type);
        }
    }

    private void addRadioList(OptionCategory category) {
        List<RadioButton> buttons = new ArrayList<>();

        // AccountSettingsPresenter marca «Ninguna» siempre (isSelected=true) y además la cuenta activa.
        // Como los RadioButton van sueltos (sin RadioGroup), quedaban dos marcados: gana el último seleccionado.
        int lastSelected = -1;
        int i = 0;
        for (OptionItem item : category.options) {
            if (item.isSelected()) {
                lastSelected = i;
            }
            i++;
        }

        i = 0;
        for (OptionItem item : category.options) {
            RadioButton radio = new RadioButton(this);
            radio.setText(withDescription(item));
            radio.setChecked(i++ == lastSelected);
            styleItem(radio);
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
        styleItem(check);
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
        TextView button = new TextView(this);
        styleItem(button);
        button.setText(item.getTitle());
        button.setOnClickListener(v -> item.onSelect(true));
        mContent.addView(button);
    }

    private void addTextItem(OptionItem item, boolean clickable) {
        TextView text = new TextView(this);
        text.setText(withDescription(item));
        styleItem(text);
        // Los ítems de lista de texto (p. ej. «Cerrar sesión») se tocan como en TV: onSelect(true).
        // El texto largo es solo lectura: sin fondo táctil ni listener.
        if (clickable) {
            text.setOnClickListener(v -> item.onSelect(true));
        } else {
            text.setBackground(null);
        }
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
