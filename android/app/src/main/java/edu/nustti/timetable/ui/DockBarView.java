package edu.nustti.timetable.ui;

import android.content.Context;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.util.AttributeSet;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.animation.DecelerateInterpolator;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.Nullable;

import edu.nustti.timetable.R;

/**
 * 底部导航栏（纸面版）：整宽纸面直栏，顶部一条发丝线，不再是悬浮毛玻璃胶囊。
 *
 * <p>选中态：顶部一小段荧光笔色条 + 墨色图标/文字；未选中：弱化墨灰。点击只有 160ms 的
 * 0.94 → 1 轻微缩放反馈（DecelerateInterpolator），不弹跳、不位移。</p>
 */
public class DockBarView extends LinearLayout {

    /** Dock 图标点击回调（position：0 整周 / 1 今日 / 2 电费 / 3 设置；电费为动作项，不占页签选中态）。 */
    public interface OnDockItemSelectedListener {
        void onDockItemSelected(int position);
    }

    /** 电费项：打开独立页面（ElectricityActivity），不改变当前选中的页签。 */
    public static final int ITEM_ELECTRICITY = 2;

    private static final int ITEM_COUNT = 4;
    private static final int COLOR_INK = 0xFF1F1B16;
    private static final int COLOR_MUTED = 0xFF7B7266;
    private static final int COLOR_ACCENT = 0xFFF5C84B;

    private final View[] itemViews = new View[ITEM_COUNT];
    private final View[] itemBars = new View[ITEM_COUNT];
    private final ImageView[] itemIcons = new ImageView[ITEM_COUNT];
    private final TextView[] itemLabels = new TextView[ITEM_COUNT];

    private int selectedIndex = 0;
    private OnDockItemSelectedListener listener;

    public DockBarView(Context context) {
        this(context, null);
    }

    public DockBarView(Context context, @Nullable AttributeSet attrs) {
        this(context, attrs, 0);
    }

    public DockBarView(Context context, @Nullable AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        setOrientation(HORIZONTAL);
        setBackgroundResource(R.drawable.bg_dock);
        buildItems(context);
        updateItems(false);
    }

    private void buildItems(Context context) {
        int[] iconRes = {R.drawable.ic_dock_week, R.drawable.ic_dock_today,
                R.drawable.ic_dock_electricity, R.drawable.ic_dock_settings};
        String[] labels = {"整周", "今日", "电费", "设置"};
        int itemH = dp(64);
        for (int i = 0; i < ITEM_COUNT; i++) {
            LinearLayout item = new LinearLayout(context);
            item.setOrientation(VERTICAL);
            item.setGravity(Gravity.CENTER_HORIZONTAL);
            item.setClickable(true);
            item.setFocusable(true);
            LayoutParams lp = new LayoutParams(0, itemH, 1f);
            item.setLayoutParams(lp);

            // 顶部荧光笔短横：仅选中项可见，作为导航的唯一点缀
            View bar = new View(context);
            GradientDrawable barBg = new GradientDrawable();
            barBg.setShape(GradientDrawable.RECTANGLE);
            barBg.setCornerRadius(dp(2));
            barBg.setColor(COLOR_ACCENT);
            bar.setBackground(barBg);
            LayoutParams blp = new LayoutParams(dp(24), dp(3));
            blp.topMargin = dp(8);
            bar.setLayoutParams(blp);
            item.addView(bar);
            itemBars[i] = bar;

            ImageView icon = new ImageView(context);
            icon.setImageResource(iconRes[i]);
            LayoutParams ilp = new LayoutParams(dp(24), dp(24));
            ilp.topMargin = dp(6);
            icon.setLayoutParams(ilp);
            item.addView(icon);
            itemIcons[i] = icon;

            TextView label = new TextView(context);
            label.setText(labels[i]);
            label.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f);
            label.setGravity(Gravity.CENTER);
            LayoutParams tlp = new LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT);
            tlp.topMargin = dp(2);
            label.setLayoutParams(tlp);
            item.addView(label);
            itemLabels[i] = label;

            final int position = i;
            item.setOnClickListener(new OnClickListener() {
                @Override
                public void onClick(View v) {
                    if (position == ITEM_ELECTRICITY) {
                        // 动作项：只做按压反馈并通知宿主打开页面，不改变页签选中态
                        bounceIcon(position);
                        if (listener != null) {
                            listener.onDockItemSelected(position);
                        }
                        return;
                    }
                    select(position, true);
                }
            });
            itemViews[i] = item;
            addView(item);
        }
    }

    // ------------------------------------------------------------------ //
    // 对外接口
    // ------------------------------------------------------------------ //

    public void setOnDockItemSelectedListener(OnDockItemSelectedListener listener) {
        this.listener = listener;
    }

    /** 保留旧接口：纸面主题不再有玻璃氛围色，忽略即可。 */
    public void setThemeColor(int color) {
        // 纸面主题不使用吸色氛围层
    }

    /** 保留旧接口：刷新背景（纸面静态背景无需重建）。 */
    public void refreshBlurBackground() {
        // 纸面主题无模糊层
    }

    /** ViewPager 页面切换后同步选中态（不触发回调）。 */
    public void setSelectedIndex(int index) {
        if (index < 0 || index >= ITEM_COUNT || index == selectedIndex) {
            return;
        }
        selectedIndex = index;
        updateItems(false);
    }

    /** 点击 Dock 图标：切换页面并播放一次轻微的按压缩放。 */
    public void select(int index, boolean animate) {
        if (index < 0 || index >= ITEM_COUNT || index == ITEM_ELECTRICITY) {
            return;
        }
        boolean changed = index != selectedIndex;
        selectedIndex = index;
        if (changed && listener != null) {
            listener.onDockItemSelected(index);
        }
        updateItems(animate && changed);
    }

    private void bounceIcon(int index) {
        if (index < 0 || index >= ITEM_COUNT) {
            return;
        }
        final ImageView icon = itemIcons[index];
        icon.animate().cancel();
        icon.setScaleX(0.94f);
        icon.setScaleY(0.94f);
        icon.animate().scaleX(1f).scaleY(1f)
                .setDuration(160)
                .setInterpolator(new DecelerateInterpolator())
                .start();
    }

    private void updateItems(boolean animate) {
        for (int i = 0; i < ITEM_COUNT; i++) {
            boolean selected = i == selectedIndex;
            itemBars[i].setVisibility(selected ? VISIBLE : INVISIBLE);
            itemIcons[i].setColorFilter(selected ? COLOR_INK : COLOR_MUTED);
            itemLabels[i].setTextColor(selected ? COLOR_INK : COLOR_MUTED);
            itemLabels[i].setTypeface(selected
                    ? Typeface.create("sans-serif-medium", Typeface.NORMAL)
                    : Typeface.DEFAULT);
            if (selected && animate) {
                bounceIcon(i);
            }
        }
    }

    private int dp(int value) {
        return Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, value,
                getResources().getDisplayMetrics()));
    }
}
