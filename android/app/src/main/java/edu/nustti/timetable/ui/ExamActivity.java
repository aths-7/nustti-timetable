package edu.nustti.timetable.ui;

import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;

import java.text.SimpleDateFormat;
import java.util.Calendar;
import java.util.Date;
import java.util.Locale;

import edu.nustti.timetable.R;
import edu.nustti.timetable.api.Async;
import edu.nustti.timetable.data.ExamRepository;
import edu.nustti.timetable.data.SessionStore;
import edu.nustti.timetable.model.Exam;
import edu.nustti.timetable.model.ExamResult;

/**
 * 考试安排页：展示从教务系统官网查询到的本学期考试安排（课程、时间、考场、座位号），
 * 带倒计时与本地缓存；进入页面先展示缓存再后台刷新。
 */
public class ExamActivity extends AppCompatActivity {

    private ExamRepository repository;
    private SessionStore store;
    private LinearLayout examList;
    private TextView tvEmpty;
    private TextView tvSummary;
    private TextView tvTerm;
    private TextView btnRefresh;
    private boolean refreshing;
    private Toast toast;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_exam);
        repository = new ExamRepository(this);
        store = repository.store();

        examList = findViewById(R.id.examList);
        tvEmpty = findViewById(R.id.tvExamEmpty);
        tvSummary = findViewById(R.id.tvExamSummary);
        tvTerm = findViewById(R.id.tvExamTerm);
        btnRefresh = findViewById(R.id.btnRefresh);

        findViewById(R.id.btnBack).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                finish();
            }
        });
        btnRefresh.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                refresh(true);
            }
        });

        ExamResult cached = repository.cached();
        if (cached != null) {
            render(cached, store.examsTime());
        } else {
            tvTerm.setText("学期：" + termText());
            showEmpty("正在查询考试安排…");
        }
        refresh(false);
    }

    private String termText() {
        String label = store.getTermLabel();
        if (label != null && !label.isEmpty()) {
            return label;
        }
        String term = store.getTerm();
        return term == null || term.isEmpty() ? "当前学期" : term;
    }

    private void refresh(final boolean userTriggered) {
        if (refreshing) {
            return;
        }
        if (store.getStudentId().isEmpty() || store.getPassword().isEmpty()) {
            if (userTriggered) {
                tip("请先在登录页填写学号与密码");
            }
            if (repository.cached() == null) {
                showEmpty("尚未登录教务系统，请先登录并刷新课表后再查看考试安排。");
            }
            return;
        }
        refreshing = true;
        btnRefresh.setAlpha(0.5f);
        if (userTriggered) {
            tip("正在查询考试安排…");
        }
        Async.run(new Async.Task<ExamResult>() {
            @Override
            public ExamResult run() throws Exception {
                return repository.fetch();
            }
        }, new Async.Done<ExamResult>() {
            @Override
            public void onResult(ExamResult result) {
                refreshing = false;
                btnRefresh.setAlpha(1f);
                if (isFinishing() || isDestroyed()) {
                    return;
                }
                render(result, store.examsTime());
                if (userTriggered) {
                    if (result.exams == null || result.exams.isEmpty()) {
                        tip("查询完成：暂无考试安排");
                    } else {
                        tip("已更新：" + result.exams.size() + " 场考试");
                    }
                }
            }
        }, new Async.Fail() {
            @Override
            public void onError(Exception e) {
                refreshing = false;
                btnRefresh.setAlpha(1f);
                String msg = e == null || e.getMessage() == null ? "未知错误" : e.getMessage();
                if (repository.cached() != null) {
                    if (userTriggered) {
                        tip("刷新失败：" + msg);
                    }
                } else {
                    showEmpty("查询失败：" + msg + "\n\n可稍后点击右上角「刷新」重试。");
                }
            }
        });
    }

    private void render(ExamResult result, long updatedAt) {
        if (result == null) {
            return;
        }
        String label = result.termLabel;
        if (label == null || label.isEmpty()) {
            label = termText();
        }
        String timeText = updatedAt <= 0 ? "" : " · 更新于 "
                + new SimpleDateFormat("MM-dd HH:mm", Locale.CHINA).format(new Date(updatedAt));
        tvTerm.setText("学期：" + label + timeText);

        examList.removeAllViews();
        if (result.exams == null || result.exams.isEmpty()) {
            tvSummary.setText("");
            showEmpty((result.message == null || result.message.isEmpty())
                    ? "当前学期暂无考试安排" : result.message);
            return;
        }
        tvEmpty.setVisibility(View.GONE);
        tvSummary.setText(buildSummary(result));
        for (Exam exam : result.exams) {
            examList.addView(buildExamCard(exam));
        }
    }

    private void showEmpty(String text) {
        examList.removeAllViews();
        tvEmpty.setText(text);
        tvEmpty.setVisibility(View.VISIBLE);
    }

    private String buildSummary(ExamResult result) {
        int total = result.exams.size();
        long now = System.currentTimeMillis();
        Exam next = null;
        for (Exam e : result.exams) {
            long st = e.startAt();
            if (st != Long.MAX_VALUE && st >= now - 60_000L) {
                if (next == null || st < next.startAt()) {
                    next = e;
                }
            }
        }
        if (next == null) {
            return "共 " + total + " 场 · 均已结束";
        }
        SimpleDateFormat fmt = new SimpleDateFormat("MM-dd HH:mm", Locale.CHINA);
        String when = next.startAt() == Long.MAX_VALUE ? next.time : fmt.format(new Date(next.startAt()));
        return "共 " + total + " 场 · 最近一场：" + next.course + " " + when + "（" + countdownText(next) + "）";
    }

    private View buildExamCard(Exam exam) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(16);
        card.setPadding(pad, pad, pad, pad);
        GradientDrawable bg = new GradientDrawable();
        bg.setShape(GradientDrawable.RECTANGLE);
        bg.setCornerRadius(dp(12));
        bg.setColor(0xFFFFFDF8);
        bg.setStroke(Math.max(1, dp(1)), 0x141F1B16);
        card.setBackground(bg);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(8);
        card.setLayoutParams(lp);

        // 顶部：时间 + 倒计时
        LinearLayout top = new LinearLayout(this);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);
        TextView tvTime = new TextView(this);
        tvTime.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
        tvTime.setTextColor(0xFF5E554A);
        tvTime.setText(formatTimeLine(exam));
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        tvTime.setLayoutParams(tlp);
        top.addView(tvTime);

        TextView tvCountdown = new TextView(this);
        tvCountdown.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        tvCountdown.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        tvCountdown.setTextColor(countdownColor(exam));
        tvCountdown.setText(countdownText(exam));
        top.addView(tvCountdown);
        card.addView(top);

        // 课程名
        TextView tvCourse = new TextView(this);
        tvCourse.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f);
        tvCourse.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        tvCourse.setTextColor(0xFF1F1B16);
        tvCourse.setText(exam.course.isEmpty() ? "（未命名考试）" : exam.course);
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        clp.topMargin = dp(6);
        tvCourse.setLayoutParams(clp);
        card.addView(tvCourse);

        // 考场 / 座位
        StringBuilder place = new StringBuilder();
        if (!exam.room.isEmpty()) {
            place.append("考场：").append(exam.room);
        }
        if (!exam.seat.isEmpty()) {
            if (place.length() > 0) {
                place.append("   ");
            }
            place.append("座位：").append(exam.seat);
        }
        if (!place.toString().isEmpty()) {
            TextView tvPlace = new TextView(this);
            tvPlace.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f);
            tvPlace.setTextColor(0xFF5E554A);
            tvPlace.setText(place.toString());
            LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            plp.topMargin = dp(6);
            tvPlace.setLayoutParams(plp);
            card.addView(tvPlace);
        }

        // 附加信息（考试名称 / 校区 / 教师 / 其他列）
        StringBuilder extra = new StringBuilder();
        appendPart(extra, exam.examName);
        appendPart(extra, exam.campus);
        appendPart(extra, exam.teacher);
        appendPart(extra, exam.extra);
        if (extra.length() > 0) {
            TextView tvExtra = new TextView(this);
            tvExtra.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
            tvExtra.setTextColor(0xFF7B7266);
            tvExtra.setText(extra.toString());
            LinearLayout.LayoutParams elp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            elp.topMargin = dp(4);
            tvExtra.setLayoutParams(elp);
            card.addView(tvExtra);
        }
        // 时间原文无法解析时（例如无固定日期），在底部补一行原始时间
        if (exam.startAt() == Long.MAX_VALUE && !exam.time.isEmpty()) {
            TextView tvRaw = new TextView(this);
            tvRaw.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
            tvRaw.setTextColor(0xFF7B7266);
            tvRaw.setText("时间：" + exam.time);
            LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            rlp.topMargin = dp(4);
            tvRaw.setLayoutParams(rlp);
            card.addView(tvRaw);
        }
        return card;
    }

    private static void appendPart(StringBuilder sb, String part) {
        if (part == null || part.trim().isEmpty()) {
            return;
        }
        if (sb.length() > 0) {
            sb.append(" · ");
        }
        sb.append(part.trim());
    }

    private String formatTimeLine(Exam exam) {
        if (exam.startAt() == Long.MAX_VALUE) {
            return exam.time.isEmpty() ? "时间待定" : exam.time;
        }
        Calendar c = Calendar.getInstance();
        c.setTimeInMillis(exam.startAt());
        String[] week = {"周日", "周一", "周二", "周三", "周四", "周五", "周六"};
        StringBuilder sb = new StringBuilder();
        sb.append(new SimpleDateFormat("MM-dd", Locale.CHINA).format(c.getTime()));
        sb.append(" ").append(week[c.get(Calendar.DAY_OF_WEEK) - 1]);
        if (hasTimePart(exam.time)) {
            long end = exam.endAt();
            SimpleDateFormat hm = new SimpleDateFormat("HH:mm", Locale.CHINA);
            sb.append(" ").append(hm.format(c.getTime()));
            if (end != Long.MAX_VALUE && end > exam.startAt()) {
                sb.append("-").append(hm.format(new Date(end)));
            }
        }
        return sb.toString();
    }

    private boolean hasTimePart(String timeText) {
        return timeText != null && timeText.matches("(?s).*\\d{1,2}\\s*[:：]\\s*\\d{2}.*");
    }

    private String countdownText(Exam exam) {
        long st = exam.startAt();
        if (st == Long.MAX_VALUE) {
            return "待定";
        }
        long now = System.currentTimeMillis();
        long end = exam.endAt();
        if (end != Long.MAX_VALUE && end > st && now > end) {
            return "已结束";
        }
        if (now >= st && (end == Long.MAX_VALUE || end <= st || now <= end)) {
            return now <= st + 60_000L ? "今天" : "进行中";
        }
        int days = dayDiff(now, st);
        if (days <= 0) {
            return "今天";
        }
        if (days == 1) {
            return "明天";
        }
        return days + " 天后";
    }

    private int countdownColor(Exam exam) {
        String text = countdownText(exam);
        if ("已结束".equals(text)) {
            return 0xFF7B7266;
        }
        if (text.endsWith("天后")) {
            try {
                int days = Integer.parseInt(text.replace("天后", "").trim());
                return days <= 3 ? 0xFFB3261E : 0xFF16A34A;
            } catch (Exception ignored) {
                // 兜底用语义绿
            }
        }
        return "进行中".equals(text) || "今天".equals(text) ? 0xFFB45309 : 0xFF16A34A;
    }

    private static int dayDiff(long from, long to) {
        Calendar a = Calendar.getInstance();
        a.setTimeInMillis(from);
        Calendar b = Calendar.getInstance();
        b.setTimeInMillis(to);
        a.set(Calendar.HOUR_OF_DAY, 0);
        a.set(Calendar.MINUTE, 0);
        a.set(Calendar.SECOND, 0);
        a.set(Calendar.MILLISECOND, 0);
        b.set(Calendar.HOUR_OF_DAY, 0);
        b.set(Calendar.MINUTE, 0);
        b.set(Calendar.SECOND, 0);
        b.set(Calendar.MILLISECOND, 0);
        return (int) Math.round((b.getTimeInMillis() - a.getTimeInMillis()) / 86400000.0);
    }

    private int dp(float value) {
        return Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, value,
                getResources().getDisplayMetrics()));
    }

    private void tip(String text) {
        if (toast != null) {
            toast.cancel();
        }
        toast = Toast.makeText(this, text, Toast.LENGTH_SHORT);
        toast.show();
    }
}
