package com.liskovsoft.smartyoutubetv2.mobile;

import android.app.Activity;
import android.app.Dialog;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.os.Bundle;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.bumptech.glide.Glide;
import com.bumptech.glide.load.engine.DiskCacheStrategy;
import com.liskovsoft.mediaserviceinterfaces.oauth.Account;
import com.liskovsoft.smartyoutubetv2.common.app.presenters.YTSignInPresenter;
import com.liskovsoft.smartyoutubetv2.common.app.presenters.BrowsePresenter;
import com.liskovsoft.smartyoutubetv2.common.app.presenters.dialogs.AccountSelectionPresenter;
import com.liskovsoft.smartyoutubetv2.common.misc.MediaServiceManager;
import com.liskovsoft.youtubeapi.service.YouTubeServiceManager;

import java.util.List;

/**
 * Recuadro flotante «Cuentas». Sin sesión solo ofrece «Añadir cuenta». Con sesión muestra la cuenta activa,
 * las demás (tocar una la selecciona) y «Cerrar sesión». Cambiar o quitar la cuenta avisa por
 * MediaServiceManager, así que BrowseFragment refresca solo la pestaña «Tú».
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

        Account active = MediaServiceManager.instance().getSelectedAccount();
        boolean hasSession = active != null && !active.isEmpty();
        setContentView(hasSession ? R.layout.dialog_mobile_accounts_session : R.layout.dialog_mobile_accounts);
        setCanceledOnTouchOutside(true);

        Window window = getWindow();
        if (window != null) {
            // El fondo lo pinta el layout (esquinas redondeadas); la ventana queda transparente con velo #00000099
            window.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            window.setDimAmount(0x99 / 255f);
        }

        View.OnClickListener add = v -> {
            dismiss();
            YTSignInPresenter.instance(mActivity).start();
        };
        findViewById(R.id.accounts_add_icon).setOnClickListener(add);

        if (!hasSession) {
            findViewById(R.id.accounts_add_row).setOnClickListener(add);
            return;
        }
        bindSession(active);
    }

    private void bindSession(Account active) {
        text(R.id.accounts_active_name, active.getName());
        text(R.id.accounts_active_email, active.getEmail());
        text(R.id.accounts_active_row_name, !TextUtils.isEmpty(active.getName()) ? active.getName() : active.getEmail());
        text(R.id.accounts_active_handle, active.getChannelName());
        loadAvatar((ImageView) findViewById(R.id.accounts_active_avatar), active.getAvatarImageUrl(), 48);

        // Misma lista que usa AccountSettingsPresenter: en memoria, sin red
        List<Account> accounts = YouTubeServiceManager.instance().getSignInService().getAccounts();
        LinearLayout list = findViewById(R.id.accounts_list);
        if (accounts != null) {
            for (Account account : accounts) {
                if (account == null || account.isSelected() || account.isEmpty()) {
                    continue;
                }
                addOtherAccount(list, account);
            }
        }
        if (list.getChildCount() == 0) {
            findViewById(R.id.accounts_others).setVisibility(View.GONE);
            findViewById(R.id.accounts_others_divider).setVisibility(View.GONE);
        }

        // Quita la cuenta activa, como AccountSettingsPresenter.removeAccount; el aviso de cambio deja «Tú» sin sesión
        findViewById(R.id.accounts_sign_out).setOnClickListener(v -> {
            dismiss();
            YouTubeServiceManager.instance().getSignInService().removeAccount(active);
            BrowsePresenter.instance(mActivity).refresh(false);
        });
    }

    private void addOtherAccount(LinearLayout list, Account account) {
        TextView email = new TextView(mActivity);
        email.setText(account.getEmail());
        email.setTextColor(0xFFDDDDDD);
        email.setTextSize(15);
        email.setMaxLines(1);
        email.setEllipsize(TextUtils.TruncateAt.END);
        email.setPadding(dp(24), dp(12), dp(24), dp(4));
        list.addView(email, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        LinearLayout row = new LinearLayout(mActivity);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(24), dp(8), dp(24), dp(8));
        android.util.TypedValue out = new android.util.TypedValue();
        mActivity.getTheme().resolveAttribute(android.R.attr.selectableItemBackground, out, true);
        row.setBackgroundResource(out.resourceId);

        ImageView avatar = new ImageView(mActivity);
        row.addView(avatar, new LinearLayout.LayoutParams(dp(40), dp(40)));
        loadAvatar(avatar, account.getAvatarImageUrl(), 40);

        LinearLayout texts = new LinearLayout(mActivity);
        texts.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams textsLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        textsLp.setMarginStart(dp(16));
        row.addView(texts, textsLp);

        TextView name = new TextView(mActivity);
        name.setText(!TextUtils.isEmpty(account.getName()) ? account.getName() : account.getEmail());
        name.setTextColor(0xFFFFFFFF);
        name.setTextSize(17);
        name.setMaxLines(1);
        name.setEllipsize(TextUtils.TruncateAt.END);
        texts.addView(name);

        if (!TextUtils.isEmpty(account.getChannelName())) {
            TextView handle = new TextView(mActivity);
            handle.setText(account.getChannelName());
            handle.setTextColor(0xFFAAAAAA);
            handle.setTextSize(14);
            handle.setMaxLines(1);
            texts.addView(handle);
        }

        row.setOnClickListener(v -> {
            dismiss();
            AccountSelectionPresenter.instance(mActivity).selectAccount(account);
        });
        list.addView(row, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
    }

    private void text(int id, String value) {
        TextView view = findViewById(id);
        view.setText(value);
        view.setVisibility(TextUtils.isEmpty(value) ? View.GONE : View.VISIBLE);
    }

    private void loadAvatar(ImageView view, String url, int sizeDp) {
        if (TextUtils.isEmpty(url)) {
            return;
        }
        Glide.with(view)
                .load(url)
                .override(dp(sizeDp), dp(sizeDp))
                .circleCrop()
                .diskCacheStrategy(DiskCacheStrategy.ALL)
                .into(view);
    }

    private int dp(int value) {
        return Math.round(value * mActivity.getResources().getDisplayMetrics().density);
    }
}
