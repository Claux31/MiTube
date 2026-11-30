package com.liskovsoft.smartyoutubetv2.mobile;

import android.content.Context;
import android.util.AttributeSet;
import android.view.MotionEvent;
import android.view.ViewConfiguration;

import androidx.core.view.GravityCompat;
import androidx.drawerlayout.widget.DrawerLayout;

/**
 * DrawerLayout que abre el menú con un deslizamiento horizontal hacia la derecha que empieza en una franja
 * cercana al borde izquierdo (entre 20dp y 72dp).<br/>
 * El borde propio de DrawerLayout (20dp) no sirve en el Samsung A33: su gesto "atrás" se queda con los primeros
 * ~14dp aunque el sistema use botones y no respeta setSystemGestureExclusionRects. Con esta franja el gesto
 * queda fuera de esa zona. El menú se abre con animación completa al detectar el gesto (no sigue el dedo).
 */
public class EdgeDrawerLayout extends DrawerLayout {
    private final float mMinStartX;
    private final float mMaxStartX;
    private final int mSlop;
    private float mDownX;
    private float mDownY;
    private boolean mTracking;

    public EdgeDrawerLayout(Context context) {
        this(context, null);
    }

    public EdgeDrawerLayout(Context context, AttributeSet attrs) {
        super(context, attrs);
        float density = context.getResources().getDisplayMetrics().density;
        mMinStartX = 20 * density;
        mMaxStartX = 72 * density;
        mSlop = ViewConfiguration.get(context).getScaledTouchSlop();
    }

    @Override
    public boolean onInterceptTouchEvent(MotionEvent ev) {
        switch (ev.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                mDownX = ev.getX();
                mDownY = ev.getY();
                // Solo con el menú cerrado y empezando en la franja
                mTracking = !isDrawerOpen(GravityCompat.START) && mDownX >= mMinStartX && mDownX <= mMaxStartX;
                break;
            case MotionEvent.ACTION_MOVE:
                if (mTracking) {
                    float dx = ev.getX() - mDownX;
                    float dy = Math.abs(ev.getY() - mDownY);

                    // Se decide con el primer MOVE que pase el slop: un fling rápido trae pocos MOVE
                    // y con saltos grandes, así que no se puede esperar a acumular desplazamiento.
                    if (dx > mSlop && dx > dy * 1.5f) {
                        mTracking = false;
                        openDrawer(GravityCompat.START);
                        // Cancela el toque en el contenido (si no, soltar sobre un video lo abriría)
                        return true;
                    } else if (dy > mSlop || dx < -mSlop) {
                        mTracking = false; // desplazamiento vertical de la lista, o hacia la izquierda
                    }
                }
                break;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                mTracking = false;
                break;
            default:
                break;
        }

        return super.onInterceptTouchEvent(ev);
    }
}
