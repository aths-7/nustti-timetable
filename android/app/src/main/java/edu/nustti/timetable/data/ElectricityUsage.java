package edu.nustti.timetable.data;

import com.google.gson.Gson;
import com.google.gson.reflect.TypeToken;

import java.lang.reflect.Type;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Iterator;
import java.util.List;

/**
 * 宿舍电量采样与「还能用多久」估算（纯 Java，不依赖 Android，便于单测）。
 *
 * <p>数据来源：每次查询到的剩余电量（度）+ 本机时间戳。估算口径：</p>
 * <ul>
 *   <li>取最近 7 天窗口内的采样点（若最早点早于窗口则从窗口内第一个点开始）；</li>
 *   <li>相邻两点读数下降记作用电；读数上升视为充值，跳过该跳变不计入用量；</li>
 *   <li>日均用量 = 窗口内总用电 / 覆盖天数；剩余可用天数 = 当前电量 / 日均用量；</li>
 *   <li>采样覆盖不足 6 小时或窗口内没有任何下降时，返回不可用并说明原因。</li>
 * </ul>
 */
public final class ElectricityUsage {

    private static final Gson GSON = new Gson();
    private static final long DAY_MS = 24L * 60 * 60 * 1000;
    /** 估算窗口：最近 7 天。 */
    public static final int WINDOW_DAYS = 7;
    /** 采样覆盖不足 6 小时不做估算（误差太大）。 */
    private static final long MIN_SPAN_MS = 6L * 60 * 60 * 1000;
    /** 低于该日均用量（度/天）视为几乎无用电。 */
    private static final double MIN_AVG_PER_DAY = 0.05;
    /** 同一分钟内重复查询只保留最后一条。 */
    private static final long DEDUPE_MS = 60L * 1000;
    /** 本地最多保留 21 天、400 个采样点。 */
    private static final long KEEP_MS = 21L * DAY_MS;
    private static final int MAX_SAMPLES = 400;

    private ElectricityUsage() {
    }

    public static class Sample {
        public long t;
        public double q;

        public Sample() {
        }

        public Sample(long t, double q) {
            this.t = t;
            this.q = q;
        }
    }

    public static class Estimate {
        /** 是否可给出估算。 */
        public boolean usable;
        /** 不可用时的原因说明（给界面直接显示）。 */
        public String reason = "";
        /** 窗口内总用电（度）。 */
        public double used;
        /** 窗口覆盖天数。 */
        public double spanDays;
        /** 窗口内采样点数。 */
        public int sampleCount;
        /** 日均用量（度/天）。 */
        public double avgPerDay;
        /** 预计还能用多少天。 */
        public double daysLeft;
        /** 预计用完的时间戳（毫秒）。 */
        public long until;
        /** 窗口内被识别为充值的次数。 */
        public int rechargeCount;
    }

    public static List<Sample> parse(String json) {
        if (json == null || json.trim().isEmpty()) {
            return new ArrayList<>();
        }
        try {
            Type type = new TypeToken<List<Sample>>() {
            }.getType();
            List<Sample> list = GSON.fromJson(json, type);
            if (list == null) {
                return new ArrayList<>();
            }
            sortAndClean(list);
            return list;
        } catch (Exception e) {
            return new ArrayList<>();
        }
    }

    public static String toJson(List<Sample> samples) {
        return GSON.toJson(samples == null ? new ArrayList<Sample>() : samples);
    }

    /** 追加一次采样：1 分钟内重复则覆盖最后一条；裁剪到 21 天内且最多 400 条。 */
    public static void addSample(List<Sample> samples, long t, double q) {
        if (samples == null) {
            return;
        }
        sortAndClean(samples);
        if (!samples.isEmpty()) {
            Sample last = samples.get(samples.size() - 1);
            if (t - last.t <= DEDUPE_MS && t >= last.t) {
                last.t = t;
                last.q = q;
                prune(samples, t);
                return;
            }
        }
        samples.add(new Sample(t, q));
        prune(samples, t);
    }

    private static void prune(List<Sample> samples, long now) {
        long cutoff = now - KEEP_MS;
        Iterator<Sample> it = samples.iterator();
        while (it.hasNext()) {
            if (it.next().t < cutoff) {
                it.remove();
            }
        }
        while (samples.size() > MAX_SAMPLES) {
            samples.remove(0);
        }
    }

    private static void sortAndClean(List<Sample> list) {
        Iterator<Sample> it = list.iterator();
        while (it.hasNext()) {
            Sample s = it.next();
            if (s == null || Double.isNaN(s.q) || Double.isInfinite(s.q) || s.q < 0 || s.t <= 0) {
                it.remove();
            }
        }
        Collections.sort(list, new Comparator<Sample>() {
            @Override
            public int compare(Sample a, Sample b) {
                return Long.compare(a.t, b.t);
            }
        });
    }

    /**
     * 估算还能用多久。
     *
     * @param samples 全部采样点（可含 7 天以前的，内部按窗口筛选）
     * @param now     当前时间戳
     */
    public static Estimate estimate(List<Sample> samples, long now) {
        Estimate est = new Estimate();
        if (samples == null || samples.isEmpty()) {
            est.reason = "暂无采样记录，查询几次后会自动估算";
            return est;
        }
        List<Sample> sorted = new ArrayList<>(samples);
        sortAndClean(sorted);
        if (sorted.isEmpty()) {
            est.reason = "暂无有效采样记录";
            return est;
        }
        long windowStart = now - (long) WINDOW_DAYS * DAY_MS;

        // 取窗口内的采样点；若存在窗口起点之前的最后一个点，用它作为基线（它代表窗口起点的读数）
        List<Sample> window = new ArrayList<>();
        Sample baseline = null;
        for (Sample s : sorted) {
            if (s.t < windowStart) {
                baseline = s;
            } else if (s.t <= now + 60_000L) {
                window.add(s);
            }
        }
        if (baseline != null) {
            window.add(0, baseline);
        }
        if (window.isEmpty()) {
            est.reason = "近 7 天没有采样记录";
            return est;
        }
        Sample first = window.get(0);
        Sample last = window.get(window.size() - 1);
        long spanMs = last.t - first.t;
        // 计算实际覆盖时长时，若基线早于窗口起点，则从窗口起点算起
        long effectiveStart = Math.max(first.t, windowStart);
        if (baseline == null && first.t < windowStart) {
            effectiveStart = windowStart;
        }
        double spanDays = Math.max(0, (last.t - effectiveStart)) / (double) DAY_MS;
        est.sampleCount = window.size();
        est.spanDays = Math.min(WINDOW_DAYS, spanDays);

        if (window.size() < 2 || spanMs < MIN_SPAN_MS) {
            double hours = spanMs / (60.0 * 60.0 * 1000.0);
            est.reason = String.format(java.util.Locale.CHINA,
                    "正在采集用量（已覆盖 %.1f 小时，至少需要 6 小时）", hours);
            return est;
        }

        double used = 0;
        int rechargeCount = 0;
        for (int i = 1; i < window.size(); i++) {
            double prev = window.get(i - 1).q;
            double cur = window.get(i).q;
            if (cur <= prev) {
                used += prev - cur;
            } else {
                // 读数上升视为充值，不计入用电
                rechargeCount++;
            }
        }
        est.used = used;
        est.rechargeCount = rechargeCount;
        if (spanDays <= 0) {
            est.reason = "采样时间跨度异常";
            return est;
        }
        double avg = used / spanDays;
        est.avgPerDay = avg;
        if (avg < MIN_AVG_PER_DAY) {
            est.reason = used <= 0
                    ? "近 7 天读数没有下降（可能未用电或一直未采样）"
                    : "近期用电量极低，无法给出可靠估算";
            return est;
        }
        double currentQty = last.q;
        double daysLeft = currentQty / avg;
        est.daysLeft = daysLeft;
        est.until = now + (long) (daysLeft * DAY_MS);
        est.usable = true;
        return est;
    }
}
