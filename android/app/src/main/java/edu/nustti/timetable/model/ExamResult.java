package edu.nustti.timetable.model;

import java.util.ArrayList;
import java.util.List;

/** 考试安排查询结果。 */
public class ExamResult {

    public List<Exam> exams = new ArrayList<>();
    /** 查询所用学期（xnxq01id，如 2025-2026-1）。 */
    public String term = "";
    /** 学期展示名（优先取教务页面下拉框文本）。 */
    public String termLabel = "";
    /** 解析/提示信息（无数据原因等）。 */
    public String message = "";
}
