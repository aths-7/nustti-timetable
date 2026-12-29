package edu.nustti.timetable.data;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Typeface;

/** 本地配置与课表缓存（对应桌面版的 config.json + 课表缓存）。 */
public class SessionStore {

    private static final String PREF = "nustti_session";

    private static final String KEY_BASE = "baseUrl";
    private static final String KEY_STUDENT = "studentId";
    private static final String KEY_PASSWORD = "password";
    private static final String KEY_TERM = "term";
    private static final String KEY_TERM_LABEL = "termLabel";
    private static final String KEY_WEEK = "currentWeek";
    private static final String KEY_CACHE = "timetableJson";
    private static final String KEY_CACHE_AT = "timetableAt";
    private static final String KEY_CACHE_FROM = "timetableFrom";
    private static final String KEY_COURSE_TEXT_COLOR = "courseTextColor";
    private static final String KEY_COURSE_FONT = "courseFont";
    private static final String KEY_THEME_COLOR = "themeColor";
    private static final String KEY_WIDGET_ALPHA_PERCENT = "widgetAlphaPercent";
    private static final String KEY_EXAMS = "examsJson";
    private static final String KEY_EXAMS_AT = "examsAt";
    private static final String KEY_ELEC_API = "elecApiUrl";
    private static final String KEY_ELEC_SCHOOL = "elecSchoolCode";
    private static final String KEY_ELEC_PAYPRO = "elecPayProId";
    private static final String KEY_ELEC_BIZ = "elecBizType";
    private static final String KEY_ELEC_ROOM = "elecRoomVerify";
    private static final String KEY_ELEC_ROOM_LABEL = "elecRoomLabel";
    private static final String KEY_ELEC_QTY = "elecLastQty";
    private static final String KEY_ELEC_UNIT = "elecLastUnit";
    private static final String KEY_ELEC_AT = "elecLastAt";
    private static final String KEY_ELEC_DESC = "elecLastDesc";
    private static final String KEY_ELEC_ROOM_INPUT = "elecRoomInput";
    private static final String KEY_ELEC_HISTORY = "elecHistory";
    private static final String KEY_ELEC_HISTORY_ROOM = "elecHistoryRoom";

    /** 完美校园云支付网关默认地址（电费查询）。 */
    public static final String DEFAULT_ELEC_API =
            "https://cloudpaygateway.17wanxiao.com/paygateway/smallpaygateway/trade";
    /** 完美校园缴费业务类型：电 = 2（水 = 1）。 */
    public static final String DEFAULT_ELEC_BIZ = "2";
    /** 低电量提醒阈值（度）。 */
    public static final float ELEC_LOW_THRESHOLD = 20f;

    /** 课程文字颜色默认值：墨色（纸面课程块配套色）。 */
    public static final int DEFAULT_COURSE_TEXT_COLOR = 0xFF1F1B16;
    /** 顶部主题颜色默认值：荧光笔黄（仅在极少数点缀处使用）。 */
    public static final int DEFAULT_THEME_COLOR = 0xFFF5C84B;
    /** 桌面小组件整体不透明度默认值（100 = 完全不透明）。 */
    public static final int DEFAULT_WIDGET_ALPHA_PERCENT = 100;
    /** 小组件不透明度下限，避免调到完全看不见。 */
    public static final int MIN_WIDGET_ALPHA_PERCENT = 20;
    /** 字体选项标识。 */
    public static final String FONT_DEFAULT = "default";
    public static final String FONT_SERIF = "serif";
    public static final String FONT_SANS = "sans_serif";
    public static final String FONT_FANGSONG = "fangsong";
    public static final String FONT_KAITI = "kaiti";

    /** 课表数据来源：南京理工大学泰州科技学院教务系统官网（客户端直连）。 */
    public static final String DEFAULT_BASE = "https://jwgl.nustti.edu.cn";

    private final SharedPreferences prefs;

    public SessionStore(Context context) {
        this.prefs = context.getApplicationContext().getSharedPreferences(PREF, Context.MODE_PRIVATE);
    }

    public String getBaseUrl() {
        String v = prefs.getString(KEY_BASE, DEFAULT_BASE);
        return v == null || v.trim().isEmpty() ? DEFAULT_BASE : v;
    }

    public void setBaseUrl(String value) {
        prefs.edit().putString(KEY_BASE, value == null ? "" : value.trim()).apply();
    }

    public String getStudentId() {
        return prefs.getString(KEY_STUDENT, "");
    }

    public void setStudentId(String value) {
        prefs.edit().putString(KEY_STUDENT, value == null ? "" : value.trim()).apply();
    }

    public String getPassword() {
        return prefs.getString(KEY_PASSWORD, "");
    }

    public void setPassword(String value) {
        prefs.edit().putString(KEY_PASSWORD, value == null ? "" : value).apply();
    }

    public String getTerm() {
        return prefs.getString(KEY_TERM, "");
    }

    public String getTermLabel() {
        return prefs.getString(KEY_TERM_LABEL, "");
    }

    public void setTerm(String value, String label) {
        prefs.edit().putString(KEY_TERM, value == null ? "" : value)
                .putString(KEY_TERM_LABEL, label == null ? "" : label).apply();
    }

    public int getCurrentWeek() {
        return prefs.getInt(KEY_WEEK, 1);
    }

    public void setCurrentWeek(int week) {
        prefs.edit().putInt(KEY_WEEK, Math.max(1, week)).apply();
    }

    public void saveTimetable(String json, String from) {
        prefs.edit().putString(KEY_CACHE, json)
                .putLong(KEY_CACHE_AT, System.currentTimeMillis())
                .putString(KEY_CACHE_FROM, from == null ? "" : from)
                .apply();
        notifyWidget();
    }

    /** 课表缓存变化后主动刷新桌面小组件（无需等待系统轮询）。 */
    private void notifyWidget() {
        try {
            Context app = null;
            try {
                app = Class.forName("android.app.ActivityThread")
                        .getMethod("currentApplication").invoke(null) instanceof android.app.Application
                        ? (android.content.Context) Class.forName("android.app.ActivityThread")
                        .getMethod("currentApplication").invoke(null)
                        : null;
            } catch (Exception ignored) {
                app = null;
            }
            if (app == null) {
                return;
            }
            android.content.Intent intent = new android.content.Intent(
                    edu.nustti.timetable.widget.TimetableWidgetProvider.ACTION_TIMETABLE_CHANGED);
            intent.setPackage(app.getPackageName());
            app.sendBroadcast(intent);
        } catch (Exception ignored) {
            // 小组件通知失败不应影响缓存写入
        }
    }

    public String loadTimetableJson() {
        return prefs.getString(KEY_CACHE, "");
    }

    public long cacheTime() {
        return prefs.getLong(KEY_CACHE_AT, 0L);
    }

    public String cacheFrom() {
        return prefs.getString(KEY_CACHE_FROM, "");
    }

    public void clearTimetable() {
        prefs.edit().remove(KEY_CACHE).remove(KEY_CACHE_AT).remove(KEY_CACHE_FROM)
                .remove(KEY_EXAMS).remove(KEY_EXAMS_AT).apply();
        notifyWidget();
    }

    // ------------------------------------------------------------------ //
    // 考试安排缓存
    // ------------------------------------------------------------------ //

    public String loadExamsJson() {
        return prefs.getString(KEY_EXAMS, "");
    }

    public long examsTime() {
        return prefs.getLong(KEY_EXAMS_AT, 0L);
    }

    public void saveExams(String json) {
        prefs.edit().putString(KEY_EXAMS, json == null ? "" : json)
                .putLong(KEY_EXAMS_AT, System.currentTimeMillis()).apply();
    }

    // ------------------------------------------------------------------ //
    // 宿舍电费（完美校园云支付网关）配置与最近一次查询结果
    // ------------------------------------------------------------------ //

    public String getElecApiUrl() {
        String v = prefs.getString(KEY_ELEC_API, DEFAULT_ELEC_API);
        return v == null || v.trim().isEmpty() ? DEFAULT_ELEC_API : v.trim();
    }

    public String getElecSchoolCode() {
        return prefs.getString(KEY_ELEC_SCHOOL, "");
    }

    public String getElecPayProId() {
        return prefs.getString(KEY_ELEC_PAYPRO, "");
    }

    public String getElecBizType() {
        String v = prefs.getString(KEY_ELEC_BIZ, DEFAULT_ELEC_BIZ);
        return v == null || v.trim().isEmpty() ? DEFAULT_ELEC_BIZ : v.trim();
    }

    public String getElecRoomVerify() {
        return prefs.getString(KEY_ELEC_ROOM, "");
    }

    public String getElecRoomLabel() {
        return prefs.getString(KEY_ELEC_ROOM_LABEL, "");
    }

    /** 学校/缴费项目参数是否已配置。 */
    public boolean hasElecSchool() {
        return !getElecSchoolCode().isEmpty() && !getElecPayProId().isEmpty();
    }

    /** 学校参数 + 房间是否都已配置，可直接查询电量。 */
    public boolean hasElecRoom() {
        return hasElecSchool() && !getElecRoomVerify().isEmpty();
    }

    public void setElecSchool(String apiUrl, String schoolCode, String payProId, String bizType) {
        prefs.edit()
                .putString(KEY_ELEC_API, apiUrl == null || apiUrl.trim().isEmpty() ? DEFAULT_ELEC_API : apiUrl.trim())
                .putString(KEY_ELEC_SCHOOL, schoolCode == null ? "" : schoolCode.trim())
                .putString(KEY_ELEC_PAYPRO, payProId == null ? "" : payProId.trim())
                .putString(KEY_ELEC_BIZ, bizType == null || bizType.trim().isEmpty() ? DEFAULT_ELEC_BIZ : bizType.trim())
                .apply();
    }

    public void setElecRoom(String roomVerify, String roomLabel) {
        String verify = roomVerify == null ? "" : roomVerify.trim();
        prefs.edit()
                .putString(KEY_ELEC_ROOM, verify)
                .putString(KEY_ELEC_ROOM_LABEL, roomLabel == null ? "" : roomLabel.trim())
                .remove(KEY_ELEC_QTY).remove(KEY_ELEC_UNIT).remove(KEY_ELEC_AT).remove(KEY_ELEC_DESC)
                .apply();
    }

    /** 用户输入的宿舍号原文（如 5号楼616），用于回填输入框与判断是否换了宿舍。 */
    public String getElecRoomInput() {
        return prefs.getString(KEY_ELEC_ROOM_INPUT, "");
    }

    public void setElecRoomInput(String input) {
        prefs.edit().putString(KEY_ELEC_ROOM_INPUT, input == null ? "" : input.trim()).apply();
    }

    /** 采样历史 JSON（ElectricityUsage.Sample 数组）。 */
    public String loadElecHistory() {
        return prefs.getString(KEY_ELEC_HISTORY, "");
    }

    public void saveElecHistory(String json) {
        prefs.edit().putString(KEY_ELEC_HISTORY, json == null ? "" : json).apply();
    }

    /** 采样历史对应的房间标识（换宿舍后旧历史作废）。 */
    public String getElecHistoryRoom() {
        return prefs.getString(KEY_ELEC_HISTORY_ROOM, "");
    }

    public void setElecHistoryRoom(String roomVerify) {
        prefs.edit().putString(KEY_ELEC_HISTORY_ROOM, roomVerify == null ? "" : roomVerify).apply();
    }

    /** 清空采样历史（换宿舍 / 重设学校参数时）。 */
    public void clearElecHistory() {
        prefs.edit().remove(KEY_ELEC_HISTORY).remove(KEY_ELEC_HISTORY_ROOM).apply();
    }

    public void saveElecReading(String quantity, String unit, String description) {
        prefs.edit()
                .putString(KEY_ELEC_QTY, quantity == null ? "" : quantity)
                .putString(KEY_ELEC_UNIT, unit == null ? "" : unit)
                .putString(KEY_ELEC_DESC, description == null ? "" : description)
                .putLong(KEY_ELEC_AT, System.currentTimeMillis())
                .apply();
    }

    public String getElecQty() {
        return prefs.getString(KEY_ELEC_QTY, "");
    }

    public String getElecUnit() {
        return prefs.getString(KEY_ELEC_UNIT, "");
    }

    public String getElecDesc() {
        return prefs.getString(KEY_ELEC_DESC, "");
    }

    public long elecTime() {
        return prefs.getLong(KEY_ELEC_AT, 0L);
    }

    public void clearElecReading() {
        prefs.edit().remove(KEY_ELEC_QTY).remove(KEY_ELEC_UNIT).remove(KEY_ELEC_AT).remove(KEY_ELEC_DESC).apply();
    }

    // ------------------------------------------------------------------ //
    // 外观自定义：课程文字颜色 / 课程字体 / 顶部主题颜色
    // ------------------------------------------------------------------ //

    /** 课程文字颜色（ARGB int，默认白色）。 */
    public int getCourseTextColor() {
        return prefs.getInt(KEY_COURSE_TEXT_COLOR, DEFAULT_COURSE_TEXT_COLOR);
    }

    public void setCourseTextColor(int color) {
        prefs.edit().putInt(KEY_COURSE_TEXT_COLOR, color).apply();
    }

    /** 课程字体标识（默认系统字体）。 */
    public String getCourseFont() {
        return prefs.getString(KEY_COURSE_FONT, FONT_DEFAULT);
    }

    public void setCourseFont(String font) {
        prefs.edit().putString(KEY_COURSE_FONT, font == null ? FONT_DEFAULT : font).apply();
    }

    /** 顶部主题颜色（ARGB int，默认品牌蓝）。 */
    public int getThemeColor() {
        return prefs.getInt(KEY_THEME_COLOR, DEFAULT_THEME_COLOR);
    }

    public void setThemeColor(int color) {
        prefs.edit().putInt(KEY_THEME_COLOR, color).apply();
    }

    /**
     * 桌面小组件整体不透明度百分比（20 - 100）：数值越低越透明，透出桌面壁纸。
     * 改动后由外观设置页主动触发小组件重绘。
     */
    public int getWidgetAlphaPercent() {
        int v = prefs.getInt(KEY_WIDGET_ALPHA_PERCENT, DEFAULT_WIDGET_ALPHA_PERCENT);
        return Math.max(MIN_WIDGET_ALPHA_PERCENT, Math.min(100, v));
    }

    public void setWidgetAlphaPercent(int percent) {
        int clamped = Math.max(MIN_WIDGET_ALPHA_PERCENT, Math.min(100, percent));
        prefs.edit().putInt(KEY_WIDGET_ALPHA_PERCENT, clamped).apply();
    }

    /**
     * 根据字体设置返回课表文字 Typeface。Android 无内置仿宋 / 楷体字体：
     * 仿宋用 serif 近似（宋体系衬线），楷体用 cursive 近似（系统内置手写体）；
     * 黑体用 sans-serif-medium 近似。返回 null 表示系统默认字体。
     */
    public Typeface courseTypeface() {
        switch (getCourseFont()) {
            case FONT_SERIF:
                return Typeface.create("serif", Typeface.NORMAL);
            case FONT_SANS:
                return Typeface.create("sans-serif-medium", Typeface.NORMAL);
            case FONT_FANGSONG:
                return Typeface.create("serif", Typeface.NORMAL);
            case FONT_KAITI:
                return Typeface.create("cursive", Typeface.NORMAL);
            default:
                return null;
        }
    }
}
