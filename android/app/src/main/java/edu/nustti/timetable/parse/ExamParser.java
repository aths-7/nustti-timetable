package edu.nustti.timetable.parse;

import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.jsoup.select.Elements;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import edu.nustti.timetable.model.Exam;
import edu.nustti.timetable.model.ExamResult;

/**
 * 教务系统「考试安排查询」页面解析器。
 *
 * <p>正方教务不同版本的表头文字略有差异（考试科目 / 课程名称、考试时间 / 时间、
 * 考场 / 考试地点 / 教室、座位号 / 座位 等），解析时按表头关键字归类列，而不是写死列顺序，
 * 从而兼容同版本下不同学校、不同学期的页面细节差异。</p>
 */
public final class ExamParser {

    private ExamParser() {
    }

    public static ExamResult parseHtml(String html) {
        ExamResult result = new ExamResult();
        if (html == null || html.trim().isEmpty()) {
            result.message = "教务系统返回了空页面";
            return result;
        }
        Document doc;
        try {
            doc = Jsoup.parse(html);
        } catch (Exception e) {
            result.message = "页面解析失败：" + e.getMessage();
            return result;
        }
        result.termLabel = parseTermLabel(doc);

        Set<String> seen = new LinkedHashSet<>();
        List<Element> validTables = new ArrayList<>();
        for (Element table : doc.select("table")) {
            List<Exam> rows = parseTable(table, seen);
            if (rows != null) {
                validTables.add(table);
                result.exams.addAll(rows);
            }
        }
        // 按考试时间升序排列；解析不出时间（Long.MAX_VALUE）的排在最后
        java.util.Collections.sort(result.exams, new java.util.Comparator<Exam>() {
            @Override
            public int compare(Exam a, Exam b) {
                return Long.compare(a.startAt(), b.startAt());
            }
        });
        if (result.exams.isEmpty()) {
            if (validTables.isEmpty()) {
                result.message = "未在页面中找到考试安排表格（可能教务系统页面结构有变，或该入口不是考试查询页）";
            } else {
                result.message = "当前学期暂无考试安排（教务尚未发布或本学期无集中考试）";
            }
        }
        return result;
    }

    /**
     * 解析单张表格。返回 null 表示该表格不是考试安排表；返回空列表表示是考试表但没有数据行。
     */
    private static List<Exam> parseTable(Element table, Set<String> seen) {
        Elements rows = table.select("tr");
        if (rows.isEmpty()) {
            return null;
        }
        // 找到真正的表头行：跳过只有 1 个单元格的标题/分组行
        int headerIndex = -1;
        for (int i = 0; i < Math.min(rows.size(), 3); i++) {
            if (rows.get(i).children().size() >= 2) {
                headerIndex = i;
                break;
            }
        }
        if (headerIndex < 0) {
            return null;
        }
        Elements headerCells = rows.get(headerIndex).children();
        String headerText = cellsText(headerCells);
        if (!looksLikeExamHeader(headerText)) {
            return null;
        }

        int idxCourse = -1, idxTime = -1, idxRoom = -1, idxSeat = -1;
        int idxExamName = -1, idxCampus = -1, idxTeacher = -1, idxExtra = -1;
        for (int i = 0; i < headerCells.size(); i++) {
            String h = clean(headerCells.get(i).text());
            if (h.isEmpty()) {
                continue;
            }
            if (h.contains("课程") || h.contains("科目")) {
                if (idxCourse < 0) {
                    idxCourse = i;
                }
            } else if (h.contains("时间")) {
                if (idxTime < 0) {
                    idxTime = i;
                }
            } else if (h.contains("考场") || h.contains("地点") || h.contains("教室")) {
                if (idxRoom < 0) {
                    idxRoom = i;
                }
            } else if (h.contains("座位")) {
                if (idxSeat < 0) {
                    idxSeat = i;
                }
            } else if (h.contains("校区")) {
                if (idxCampus < 0) {
                    idxCampus = i;
                }
            } else if (h.contains("教师") || h.contains("老师") || h.contains("监考")) {
                if (idxTeacher < 0) {
                    idxTeacher = i;
                }
            } else if (h.contains("考试名称") || h.contains("名称") || h.contains("场次")
                    || h.contains("方式") || h.contains("形式")) {
                if (idxExamName < 0) {
                    idxExamName = i;
                }
            } else {
                idxExtra = i;
            }
        }
        if (idxCourse < 0 && idxTime < 0 && idxRoom < 0) {
            return null;
        }

        List<Exam> list = new ArrayList<>();
        for (int r = headerIndex + 1; r < rows.size(); r++) {
            Elements cells = rows.get(r).children();
            if (cells.size() < 2) {
                continue;
            }
            List<String> texts = new ArrayList<>();
            for (Element cell : cells) {
                texts.add(clean(cell.text()));
            }
            Exam exam = new Exam();
            exam.course = at(texts, idxCourse);
            exam.time = at(texts, idxTime);
            exam.room = at(texts, idxRoom);
            exam.seat = at(texts, idxSeat);
            exam.examName = at(texts, idxExamName);
            exam.campus = at(texts, idxCampus);
            exam.teacher = at(texts, idxTeacher);
            exam.extra = at(texts, idxExtra);
            exam.raw = joinNonEmpty(texts);
            // 跳过表头重复行 / 空行
            if (exam.isEmpty() || exam.time.contains("考试时间")) {
                continue;
            }
            String key = exam.course + "|" + exam.time + "|" + exam.room + "|" + exam.seat;
            if (seen.add(key)) {
                list.add(exam);
            }
        }
        return list;
    }

    private static boolean looksLikeExamHeader(String headerText) {
        if (headerText.isEmpty()) {
            return false;
        }
        if (headerText.contains("考试时间") || headerText.contains("考场")
                || headerText.contains("座位号") || headerText.contains("座位")) {
            return true;
        }
        if (headerText.contains("考试地点") || headerText.contains("考试科目")) {
            return true;
        }
        return headerText.contains("考试") && (headerText.contains("时间") || headerText.contains("地点")
                || headerText.contains("科目") || headerText.contains("课程"));
    }

    /** 读取学期下拉框当前选中项文本（没有则返回空串）。 */
    private static String parseTermLabel(Document doc) {
        for (Element select : doc.select("select")) {
            String attr = (select.attr("name") + " " + select.attr("id")).toLowerCase();
            if (!attr.contains("xnxq") && !attr.contains("xq") && !attr.contains("term")) {
                continue;
            }
            Element selected = select.select("option[selected]").first();
            if (selected == null && !select.select("option").isEmpty()) {
                selected = select.select("option").first();
            }
            if (selected != null) {
                String label = clean(selected.text());
                if (!label.isEmpty() && !label.equals("请选择") && !label.contains("请选择")) {
                    return label;
                }
            }
        }
        return "";
    }

    private static String cellsText(Elements cells) {
        StringBuilder sb = new StringBuilder();
        for (Element cell : cells) {
            sb.append(clean(cell.text())).append(" ");
        }
        return sb.toString().trim();
    }

    private static String at(List<String> list, int idx) {
        if (idx < 0 || idx >= list.size()) {
            return "";
        }
        return list.get(idx);
    }

    private static String joinNonEmpty(List<String> texts) {
        StringBuilder sb = new StringBuilder();
        for (String t : texts) {
            if (t == null || t.isEmpty()) {
                continue;
            }
            if (sb.length() > 0) {
                sb.append("  ");
            }
            sb.append(t);
        }
        return sb.toString();
    }

    public static String clean(String text) {
        if (text == null) {
            return "";
        }
        String s = text.replace('\u00A0', ' ').replace('\u3000', ' ');
        s = s.replaceAll("\\s+", " ").trim();
        return s;
    }
}
