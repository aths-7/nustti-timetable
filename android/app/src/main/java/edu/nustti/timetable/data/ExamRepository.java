package edu.nustti.timetable.data;

import android.content.Context;

import com.google.gson.Gson;

import edu.nustti.timetable.edu.JwglClient;
import edu.nustti.timetable.edu.JwglSession;
import edu.nustti.timetable.edu.LoginException;
import edu.nustti.timetable.model.ExamResult;

/**
 * 考试安排数据仓库：直连教务系统官网查询考试安排、缓存到本地，离线可看上次结果。
 *
 * <p>与 {@link TimetableRepository} 共用 {@link JwglSession} 中的登录会话与本地保存的学号/密码：
 * 会话过期时自动用已保存凭据重登一次。</p>
 */
public class ExamRepository {

    private static final Gson GSON = new Gson();

    private final Context context;
    private final SessionStore store;

    public ExamRepository(Context context) {
        this.context = context.getApplicationContext();
        this.store = new SessionStore(context);
    }

    public SessionStore store() {
        return store;
    }

    /** 读取本地缓存的考试安排，无缓存返回 null。 */
    public ExamResult cached() {
        String json = store.loadExamsJson();
        if (json == null || json.isEmpty()) {
            return null;
        }
        try {
            ExamResult r = GSON.fromJson(json, ExamResult.class);
            if (r == null) {
                return null;
            }
            if (r.exams == null) {
                r.exams = new java.util.ArrayList<>();
            }
            return r;
        } catch (Exception e) {
            return null;
        }
    }

    /** 直连教务官网查询考试安排并写缓存；无登录会话时用本地学号密码登录。 */
    public ExamResult fetch() throws Exception {
        JwglClient client = JwglSession.current();
        if (client == null || !client.isLoggedIn()) {
            client = loginJwgl();
        }
        String term = store.getTerm();
        ExamResult result;
        try {
            result = client.fetchExams(term);
        } catch (LoginException e) {
            client = loginJwgl();
            result = client.fetchExams(term);
        }
        store.saveExams(GSON.toJson(result));
        return result;
    }

    private JwglClient loginJwgl() throws Exception {
        String studentId = store.getStudentId();
        String password = store.getPassword();
        if (studentId.isEmpty() || password.isEmpty()) {
            throw new IllegalStateException("请先填写学号与密码");
        }
        JwglClient client = new JwglClient(store.getBaseUrl());
        client.login(studentId, password);
        JwglSession.set(client);
        return client;
    }
}
