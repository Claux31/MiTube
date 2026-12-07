package com.liskovsoft.smartyoutubetv2.mobile;

import android.app.Activity;
import android.app.Dialog;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.os.Bundle;
import android.view.Window;

import com.liskovsoft.smartyoutubetv2.common.app.presenters.YTSignInPresenter;

/**
 * Recuadro flotante «Cuentas». Por ahora solo ofrece «Añadir cuenta»;
 * la lista de cuentas irá en el contenedor {@code accounts_list} (paso 4).
 */
public class MobileAccountsDialog extends Dialog {
    private final Activity mActivity;

    public MobileAccountsDialog(Activity activity) {
        super(activity);
        mActivity = activity;
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        requestWindowFeature(Window.FEATURE_NO_TITLE);
        setContentView(R.layout.dialog_mobile_accounts);
        setCanceledOnTouchOutside(true);

        Window window = getWindow();
        if (window != null) {
            // El fondo lo pinta el layout (esquinas redondeadas); la ventana queda transparente con fondo atenuado
            window.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            window.setDimAmount(0.6f);
        }

        android.view.View.OnClickListener add = v -> {
            dismiss();
            YTSignInPresenter.instance(mActivity).start();
        };
        findViewById(R.id.accounts_add_icon).setOnClickListener(add);
        findViewById(R.id.accounts_add_row).setOnClickListener(add);
    }
}
