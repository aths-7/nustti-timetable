package edu.nustti.timetable.model;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** 单场考试安排（由教务系统「考试安排查询」页面解析得到）。 */
public class Exam {

    /** 考试科目 / 课程名称。 */
    public String course = "";
    /** 考试名称 / 场次（如「期末考试」「补考」），可能为空。 */
    public String examName = "";
    /** 考试时间原文（如 2026-01-10 09:00-11:00）。 */
    public String time = "";
    /** 考场 / 考试地点。 */
    public String room = "";
    /** 座位号。 */
    public String seat = "";
    /** 校区。 */
    public String campus = "";
    /** 任课教师 / 监考教师。 */
    public String teacher = "";
    /** 考试性质 / 备注等附加信息。 */
    public String extra = "";
    /** 原始行文本（兜底展示用）。 */
    public String raw = "";

    private static final Pattern DATE_RE = Pattern.compile(
            "(\\d{4})\\s*[-年/.]\\s*(\\d{1,2})\\s*[-月/.]\\s*(\\d{1,2})");
    private static final Pattern TIME_RANGE_RE = Pattern.compile(
            "(\\d{1,2})\\s*[:：]\\s*(\\d{2})(?:\\s*[-~至—–]\\s*(\\d{1,2})\\s*[:：]\\s*(\\d{2}))?");

    public boolean isEmpty() {
        return trim(course).isEmpty() && trim(time).isEmpty() && trim(room).isEmpty();
    }

    /** 解析出的考试开始时间（毫秒时间戳）；解析失败返回 Long.MAX_VALUE（排序时排最后）。 */
    public long startAt() {
        long[] parsed = parseDateTime(time);
        return parsed == null ? Long.MAX_VALUE : parsed[0];
    }

    /** 解析出的考试结束时间（毫秒时间戳）；解析失败返回 Long.MAX_VALUE。 */
    public long endAt() {
        long[] parsed = parseDateTime(time);
        return parsed == null ? Long.MAX_VALUE : parsed[1];
    }

    /** 从「2026-01-10 09:00-11:00」这类文本解析开始/结束时间；失败返回 null。 */
    public static long[] parseDateTime(String text) {
        if (text == null || text.isEmpty()) {
            return null;
        }
        Matcher dm = DATE_RE.matcher(text);
        if (!dm.find()) {
            return null;
        }
        int year = parseInt(dm.group(1), 0);
        int month = parseInt(dm.group(2), 0);
        int day = parseInt(dm.group(3), 0);
        if (year <= 0 || month <= 0 || month > 12 || day <= 0 || day > 31) {
            return null;
        }
        String rest = text.substring(dm.end());
        Matcher tm = TIME_RANGE_RE.matcher(rest);
        int sh = 0, sm = 0, eh = 0, em = 0;
        boolean hasTime = tm.find();
        if (hasTime) {
            sh = parseInt(tm.group(1), 0);
            sm = parseInt(tm.group(2), 0);
            if (tm.group(3) != null && tm.group(4) != null) {
                eh = parseInt(tm.group(3), 0);
                em = parseInt(tm.group(4), 0);
            }
        }
        java.util.Calendar c = java.util.Calendar.getInstance();
        c.clear();
        c.set(year, month - 1, day, sh, sm, 0);
        long start = c.getTimeInMillis();
        long end;
        if (hasTime && eh > 0) {
            c.set(year, month - 1, day, eh, em, 0);
            end = c.getTimeInMillis();
        } else {
            end = start;
        }
        return new long[]{start, end};
    }

    private static int parseInt(String s, int fallback) {
        try {
            return Integer.parseInt(s);
        } catch (Exception e) {
            return fallback;
        }
    }

    private static String trim(String s) {
        return s == null ? "" : s.trim();
    }
}
