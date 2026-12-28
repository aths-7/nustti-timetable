package edu.nustti.timetable.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.util.AttributeSet;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.TextView;

import androidx.annotation.Nullable;

import edu.nustti.timetable.R;

/**
 * 顶部标题栏（纸面版）：纸面底色 + 底部发丝线，左侧墨色「南泰科课表」，
 * 右侧一个安静的圆角方按钮（三个墨点）。不再使用悬浮玻璃气泡 / 投影 / 主题氛围层。
 */
public class GlassToolbarView extends FrameLayout {

    private static final float TITLE_SIZE_SP = 18f;
    private static final float MENU_BTN_DP = 40f;
    private static final int COLOR_INK = 0xFF1F1B16;
    private static final int COLOR_ICON = 0xFF5E554A;
    private static final int COLOR_RAISED = 0xFFEFE9DF;
    private static final int COLOR_HAIRLINE = 0x141F1B16;

    private final float density;
    private TextView titleView;
    private FrameLayout menuButton;

    public GlassToolbarView(Context context) {
        this(context, null);
    }

    public GlassToolbarView(Context context, @Nullable AttributeSet attrs) {
        this(context, attrs, 0);
    }

    public GlassToolbarView(Context context, @Nullable AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        density = getResources().getDisplayMetrics().density;
        setBackgroundResource(R.drawable.bg_toolbar);
        buildContent(context);
    }

    private float dp(float v) {
        return v * density;
    }

    private void buildContent(Context context) {
        titleView = new TextView(context);
        titleView.setTextColor(COLOR_INK);
        titleView.setTextSize(TypedValue.COMPLEX_UNIT_SP, TITLE_SIZE_SP);
        titleView.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        titleView.setMaxLines(1);
        FrameLayout.LayoutParams tlp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT);
        tlp.gravity = Gravity.CENTER_VERTICAL | Gravity.START;
        tlp.setMarginStart((int) dp(20f));
        addView(titleView, tlp);

        menuButton = new FrameLayout(context);
        menuButton.setClickable(true);
        menuButton.setFocusable(true);
        GradientDrawable bg = new GradientDrawable();
        bg.setShape(GradientDrawable.RECTANGLE);
        bg.setCornerRadius(dp(10f));
        bg.setColor(COLOR_RAISED);
        bg.setStroke(Math.max(1, (int) dp(1f)), COLOR_HAIRLINE);
        menuButton.setBackground(bg);
        FrameLayout.LayoutParams mlp = new FrameLayout.LayoutParams(
                (int) dp(MENU_BTN_DP), (int) dp(MENU_BTN_DP));
        mlp.gravity = Gravity.CENTER_VERTICAL | Gravity.END;
        mlp.setMarginEnd((int) dp(16f));
        menuButton.addView(new MenuDotsView(context), new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        addView(menuButton, mlp);
    }

    // ------------------------------------------------------------------ //
    // 对外接口
    // ------------------------------------------------------------------ //

    public void setTitle(CharSequence title) {
        titleView.setText(title);
    }

    /** 保留旧接口：纸面主题不再使用主题氛围色。 */
    public void setThemeColor(int color) {
        // 不使用吸色氛围层
    }

    public View getMenuButton() {
        return menuButton;
    }

    /** 三个墨点：无投影、无发光，安静地表达「更多」。 */
    private static class MenuDotsView extends View {

        private static final float DOT_R_DP = 1.7f;
        private static final float DOT_GAP_DP = 5f;

        private final Paint dotPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final float density;

        MenuDotsView(Context context) {
            super(context);
            density = context.getResources().getDisplayMetrics().density;
            dotPaint.setColor(COLOR_ICON);
        }

        private float dp(float v) {
            return v * density;
        }

        @Override
        protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            float cy = getHeight() / 2f;
            float r = dp(DOT_R_DP);
            float gap = dp(DOT_GAP_DP);
            float total = 3f * r * 2f + 2f * gap;
            float cx0 = (getWidth() - total) / 2f + r;
            for (int i = 0; i < 3; i++) {
                canvas.drawCircle(cx0 + i * (r * 2f + gap), cy, r, dotPaint);
            }
        }
    }
}
