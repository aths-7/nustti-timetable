package edu.nustti.timetable.edu;

import android.util.Base64;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.security.cert.X509Certificate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import javax.net.ssl.HostnameVerifier;
import javax.net.ssl.HttpsURLConnection;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLSession;
import javax.net.ssl.TrustManager;
import javax.net.ssl.X509TrustManager;

import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.jsoup.select.Elements;

import edu.nustti.timetable.model.ExamResult;
import edu.nustti.timetable.model.TimetableResult;
import edu.nustti.timetable.parse.ExamParser;
import edu.nustti.timetable.parse.TimetableParser;

/**
 * 南京理工大学泰州科技学院教务系统（jsxsd，湖南强智科技）直连客户端（Android 端）。
 *
 * <p>课堂课表由本类在手机端直接向教务系统官网请求获取，不再经过任何中间服务端。</p>
 *
 * <p>接口事实（本机实测确认）：</p>
 * <pre>
 * 登录页     GET  https://jwgl.nustti.edu.cn/jsxsd/
 * 登录提交   POST https://jwgl.nustti.edu.cn/jsxsd/xk/LoginToXk
 *            字段：userAccount / userPassword / encoded / pwdstr1 / pwdstr2
 *            encoded = base64(学号) + "%%%" + base64(密码)
 * 学生课表   GET/POST https://jwgl.nustti.edu.cn/jsxsd/xskb/xskb_list.do  学期参数：xnxq01id
 * </pre>
 *
 * <p>登录页只有上述五个表单字段，页面 DOM 中不存在验证码输入框，因此登录为「一次提交」。</p>
 */
public class JwglClient {

    /** 教务系统官网地址（唯一数据来源）。 */
    public static final String DEFAULT_BASE = "https://jwgl.nustti.edu.cn";

    private static final String UA =
            "Mozilla/5.0 (Linux; Android 13; Pixel 6) AppleWebKit/537.36 "
                    + "(KHTML, like Gecko) Chrome/120.0.0.0 Mobile Safari/537.36";

    private static final String[] LOGIN_MARKERS = {"LoginToXk", "userAccount"};

    private static final Pattern SHOWMSG_RE =
            Pattern.compile("id\\s*=\\s*[\"']showMsg[\"'][^>]*>(.*?)<", Pattern.CASE_INSENSITIVE | Pattern.DOTALL);
    private static final Pattern CHARSET_RE = Pattern.compile("charset=([\\w-]+)", Pattern.CASE_INSENSITIVE);
    private static final Pattern TAG_RE = Pattern.compile("<[^>]+>");

    private static final SSLContext TRUST_ALL = buildTrustAllContext();

    private final String base;
    private final Map<String, String> cookies = new LinkedHashMap<>();
    private final List<String> logs = new ArrayList<>();
    private String lastPage = "";
    private boolean loggedIn;

    public JwglClient() {
        this(DEFAULT_BASE);
    }

    public JwglClient(String baseUrl) {
        this.base = normalizeBase(baseUrl);
    }

    /** 规范化教务系统地址：空值回退官网、自动补协议、去尾部斜杠。 */
    public static String normalizeBase(String baseUrl) {
        String b = baseUrl == null ? "" : baseUrl.trim();
        if (b.isEmpty()) {
            return DEFAULT_BASE;
        }
        if (!b.startsWith("http://") && !b.startsWith("https://")) {
            b = "https://" + b;
        }
        while (b.endsWith("/")) {
            b = b.substring(0, b.length() - 1);
        }
        return b;
    }

    private static SSLContext buildTrustAllContext() {
        try {
            SSLContext ctx = SSLContext.getInstance("TLS");
            ctx.init(null, new TrustManager[]{new X509TrustManager() {
                @Override
                public void checkClientTrusted(X509Certificate[] chain, String authType) {
                }

                @Override
                public void checkServerTrusted(X509Certificate[] chain, String authType) {
                }

                @Override
                public X509Certificate[] getAcceptedIssuers() {
                    return new X509Certificate[0];
                }
            }}, new SecureRandom());
            return ctx;
        } catch (Exception e) {
            return null;
        }
    }

    // ------------------------------------------------------------------ //
    // 基础请求（HttpURLConnection + 手动 Cookie / 重定向）
    // ------------------------------------------------------------------ //

    private String get(String path, Map<String, String> query) {
        return request(path, "GET", query, null);
    }

    private String post(String path, Map<String, String> form) {
        return request(path, "POST", null, form);
    }

    private String request(String pathOrUrl, String method, Map<String, String> query, Map<String, String> form) {
        String target = pathOrUrl.startsWith("http") ? pathOrUrl : base + pathOrUrl;
        if (query != null && !query.isEmpty()) {
            target = appendQuery(target, query);
        }
        String current = target;
        String currentMethod = method;
        String currentBody = (form == null || form.isEmpty()) ? null : encodeForm(form);

        for (int hop = 0; hop < 5; hop++) {
            HttpURLConnection conn = null;
            try {
                URL url = new URL(current);
                conn = (HttpURLConnection) url.openConnection();
                if (conn instanceof HttpsURLConnection) {
                    HttpsURLConnection https = (HttpsURLConnection) conn;
                    if (TRUST_ALL != null) {
                        https.setSSLSocketFactory(TRUST_ALL.getSocketFactory());
                    }
                    https.setHostnameVerifier(new HostnameVerifier() {
                        @Override
                        public boolean verify(String hostname, SSLSession session) {
                            return true;
                        }
                    });
                }
                conn.setRequestMethod(currentMethod);
                conn.setInstanceFollowRedirects(false);
                conn.setConnectTimeout(15000);
                conn.setReadTimeout(30000);
                conn.setRequestProperty("User-Agent", UA);
                conn.setRequestProperty("Accept-Language", "zh-CN,zh;q=0.9");
                conn.setRequestProperty("Referer", base + "/jsxsd/");
                String cookieHeader = cookieHeader();
                if (!cookieHeader.isEmpty()) {
                    conn.setRequestProperty("Cookie", cookieHeader);
                }
                if (currentBody != null) {
                    byte[] bytes = currentBody.getBytes(StandardCharsets.UTF_8);
                    conn.setDoOutput(true);
                    conn.setRequestProperty("Content-Type", "application/x-www-form-urlencoded;charset=UTF-8");
                    conn.setFixedLengthStreamingMode(bytes.length);
                    OutputStream out = conn.getOutputStream();
                    out.write(bytes);
                    out.flush();
                    out.close();
                }
                int code = conn.getResponseCode();
                captureCookies(conn);
                if (code >= 300 && code < 400) {
                    String location = conn.getHeaderField("Location");
                    if (location != null && !location.isEmpty()) {
                        current = new URL(url, location).toString();
                        if (code != 307 && code != 308) {
                            currentMethod = "GET";
                            currentBody = null;
                        }
                        continue;
                    }
                }
                InputStream in = (code >= 400) ? conn.getErrorStream() : conn.getInputStream();
                byte[] raw = readAll(in);
                this.lastPage = decode(raw, conn.getContentType());
                return this.lastPage;
            } catch (JwglException e) {
                throw e;
            } catch (Exception e) {
                throw new JwglException("无法访问教务系统（" + base + "）：" + e.getMessage(), e);
            } finally {
                if (conn != null) {
                    conn.disconnect();
                }
            }
        }
        throw new JwglException("访问教务系统重定向次数过多：" + target);
    }

    private static String appendQuery(String url, Map<String, String> query) {
        StringBuilder sb = new StringBuilder(url);
        sb.append(url.contains("?") ? "&" : "?");
        boolean first = true;
        for (Map.Entry<String, String> e : query.entrySet()) {
            if (!first) {
                sb.append("&");
            }
            sb.append(enc(e.getKey())).append("=").append(enc(e.getValue()));
            first = false;
        }
        return sb.toString();
    }

    private static String encodeForm(Map<String, String> form) {
        StringBuilder sb = new StringBuilder();
        boolean first = true;
        for (Map.Entry<String, String> e : form.entrySet()) {
            if (!first) {
                sb.append("&");
            }
            sb.append(enc(e.getKey())).append("=").append(enc(e.getValue()));
            first = false;
        }
        return sb.toString();
    }

    private static String enc(String value) {
        try {
            return URLEncoder.encode(value == null ? "" : value, "UTF-8");
        } catch (Exception e) {
            return value == null ? "" : value;
        }
    }

    private String cookieHeader() {
        StringBuilder sb = new StringBuilder();
        for (Map.Entry<String, String> e : cookies.entrySet()) {
            if (sb.length() > 0) {
                sb.append("; ");
            }
            sb.append(e.getKey()).append("=").append(e.getValue());
        }
        return sb.toString();
    }

    private void captureCookies(HttpURLConnection conn) {
        Map<String, List<String>> headers = conn.getHeaderFields();
        if (headers == null) {
            return;
        }
        for (Map.Entry<String, List<String>> e : headers.entrySet()) {
            String key = e.getKey();
            if (key == null || !key.equalsIgnoreCase("Set-Cookie") || e.getValue() == null) {
                continue;
            }
            for (String raw : e.getValue()) {
                if (raw == null) {
                    continue;
                }
                int semi = raw.indexOf(';');
                String pair = (semi >= 0 ? raw.substring(0, semi) : raw).trim();
                int eq = pair.indexOf('=');
                if (eq > 0) {
                    cookies.put(pair.substring(0, eq).trim(), pair.substring(eq + 1).trim());
                }
            }
        }
    }

    private static byte[] readAll(InputStream in) throws Exception {
        if (in == null) {
            return new byte[0];
        }
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        byte[] chunk = new byte[8192];
        int n;
        while ((n = in.read(chunk)) > 0) {
            buffer.write(chunk, 0, n);
        }
        in.close();
        return buffer.toByteArray();
    }

    private static String decode(byte[] raw, String contentType) {
        Charset charset = StandardCharsets.UTF_8;
        Matcher m = CHARSET_RE.matcher(contentType == null ? "" : contentType);
        if (m.find()) {
            try {
                charset = Charset.forName(m.group(1));
            } catch (Exception ignored) {
                charset = StandardCharsets.UTF_8;
            }
        }
        return new String(raw, charset);
    }

    // ------------------------------------------------------------------ //
    // 工具方法
    // ------------------------------------------------------------------ //

    /** 复刻站点 conwork.js 的 encodeInp：base64(账号) %%% base64(密码)。 */
    public static String encodeAccount(String user, String password) {
        String account = Base64.encodeToString(
                (user == null ? "" : user).getBytes(StandardCharsets.UTF_8), Base64.NO_WRAP);
        String pass = Base64.encodeToString(
                (password == null ? "" : password).getBytes(StandardCharsets.UTF_8), Base64.NO_WRAP);
        return account + "%%%" + pass;
    }

    public static boolean isLoginPage(String html) {
        if (html == null || html.isEmpty()) {
            return false;
        }
        for (String marker : LOGIN_MARKERS) {
            if (!html.contains(marker)) {
                return false;
            }
        }
        return html.contains("xk/LoginToXk");
    }

    public static String extractMessage(String html) {
        if (html == null) {
            return "";
        }
        Matcher m = SHOWMSG_RE.matcher(html);
        if (m.find()) {
            String text = TAG_RE.matcher(m.group(1)).replaceAll("").replace("&nbsp;", " ").trim();
            if (!text.isEmpty()) {
                return text;
            }
        }
        return "";
    }

    public String base() {
        return base;
    }

    public List<String> logs() {
        return logs;
    }

    public String lastPage() {
        return lastPage;
    }

    public boolean isLoggedIn() {
        return loggedIn;
    }

    // ------------------------------------------------------------------ //
    // 登录（一次性提交，登录页无验证码）
    // ------------------------------------------------------------------ //

    /**
     * 登录教务系统官网。
     *
     * @throws LoginException 账号 / 密码错误等登录失败（message 为教务系统原文提示）
     * @throws JwglException  网络不可达、页面结构异常等
     */
    public void login(String studentId, String password) {
        logs.clear();
        loggedIn = false;
        logs.add("正在连接教务系统官网 ...");
        String html = get("/jsxsd/", null);
        if (html.contains("cas.nustti.edu.cn") || html.contains("login_slogin")) {
            throw new JwglException("教务系统跳转到统一身份认证(CAS)页面，当前版本暂不支持");
        }
        if (!isLoginPage(html)) {
            logs.add("当前会话已登录，跳过登录步骤");
            loggedIn = true;
            return;
        }
        // 优先走官网统一登录口：选课登录口的会话在部分学校会被判为「需改密」，课表打不开
        if (loginViaPortal(studentId, password)) {
            loggedIn = true;
            logs.add("登录成功");
            return;
        }
        // 回退：选课模块登录口（官网登录口不可用 / 被改密拦截时沿用旧路径）
        Map<String, String> payload = new LinkedHashMap<>();
        payload.put("userAccount", studentId);
        payload.put("userPassword", "");
        payload.put("encoded", encodeAccount(studentId, password));
        payload.put("pwdstr1", "");
        payload.put("pwdstr2", "");
        logs.add("正在提交登录信息 ...");
        html = post("/jsxsd/xk/LoginToXk", payload);
        // 账号被强制改密：会话虽建立，但业务页面会被全部拦到改密页，须给出明确指引
        if (isForceChangePasswordPage(html)) {
            loggedIn = false;
            throw new LoginException(FORCE_CHANGE_PWD_MSG);
        }
        if (isLoginPage(html)) {
            String message = extractMessage(html);
            throw new LoginException(message.isEmpty() ? "登录失败：学号或密码错误" : "登录失败：" + message);
        }
        loggedIn = true;
        logs.add("登录成功");
    }

    /** 退出登录（仅清理本地会话状态）。 */
    public void logout() {
        cookies.clear();
        loggedIn = false;
        lastPage = "";
        logs.clear();
    }

    // ------------------------------------------------------------------ //
    // 课表
    // ------------------------------------------------------------------ //

    /** 打开课表页面；指定学期时按 POST → POST → GET 顺序尝试，返回含课表数据的页面。 */
    private String openKbPage(String term) {
        String url = "/jsxsd/xskb/xskb_list.do";
        if (term == null || term.isEmpty()) {
            return get(url, null);
        }
        Map<String, String> withZs = new LinkedHashMap<>();
        withZs.put("xnxq01id", term);
        withZs.put("zs", "1");
        String html = post(url, withZs);
        if (hasTimetableData(html)) {
            return html;
        }
        Map<String, String> onlyTerm = new LinkedHashMap<>();
        onlyTerm.put("xnxq01id", term);
        html = post(url, onlyTerm);
        if (hasTimetableData(html)) {
            return html;
        }
        Map<String, String> query = new LinkedHashMap<>();
        query.put("xnxq01id", term);
        return get(url, query);
    }

    /** 教务系统「强制修改密码」页特征：该页表单 action 指向改密接口，正常业务页面不会出现。 */
    private static final String FORCE_CHANGE_PWD_MARKER = "grsz_xgmm_beg";

    /** 触发改密时的统一提示文案（登录与拉课表两条路径共用）。 */
    private static final String FORCE_CHANGE_PWD_MSG =
            "教务系统要求先修改密码：请用浏览器打开 jwgl.nustti.edu.cn 登录后完成改密，"
                    + "再回到本应用用新密码登录";

    /** 判定页面是否真的包含课表数据：仅含表头骨架的空课表页（如学期无课或数据被清理）不算。 */
    private boolean hasTimetableData(String html) {
        return html.contains("kbtable") && html.contains("kbcontent1");
    }

    /** 官网统一登录口登录页判定：页面上同时存在账号输入框与登录表单 action。 */
    public static boolean isPortalLoginPage(String html) {
        return html != null && html.contains("userAccount")
                && html.contains("Logon.do?method=logon");
    }

    /**
     * 官网登录口的凭据编码，与教务系统登录页 JS 算法完全一致：
     * 逐个取 {@code 学号%%%密码} 的字符，并在前 20 个字符后各插入 scode 的前 N 位
     * （N 取 sxh 对应位的数字），剩余部分整体拼接。
     */
    public static String encodePortal(String user, String password, String scode, String sxh) {
        String code = (user == null ? "" : user) + "%%%" + (password == null ? "" : password);
        String seq = sxh == null ? "" : sxh;
        StringBuilder enc = new StringBuilder();
        StringBuilder rest = new StringBuilder(scode == null ? "" : scode);
        for (int i = 0; i < code.length(); i++) {
            if (i >= 20) {
                enc.append(code, i, code.length());
                break;
            }
            int take = 0;
            if (i < seq.length()) {
                char c = seq.charAt(i);
                if (c >= '0' && c <= '9') {
                    take = c - '0';
                }
            }
            enc.append(code.charAt(i));
            if (take > 0 && rest.length() > 0) {
                take = Math.min(take, rest.length());
                enc.append(rest, 0, take);
                rest.delete(0, take);
            }
        }
        return enc.toString();
    }

    /**
     * 通过官网统一登录口（{@code /Logon.do?method=logon}）登录。
     *
     * <p>选课模块登录口 {@code /jsxsd/xk/LoginToXk} 建立的会话在部分学校会被判定为
     * 「需要修改密码」，课表等业务模块会被重定向到改密页；官网登录口完成 SSO 交接后
     * 会话完整，可正常读取课表。因此优先尝试本路径。</p>
     *
     * @return true 表示登录成功（会话可用）
     */
    private boolean loginViaPortal(String studentId, String password) {
        try {
            // 动态盐与会话绑定，必须先取 salt 再提交
            String sess = get("/Logon.do?method=logon&flag=sess", null);
            if (sess == null || !sess.contains("#")) {
                return false;
            }
            int idx = sess.indexOf('#');
            String scode = sess.substring(0, idx).trim();
            String sxh = sess.substring(idx + 1).trim();
            if (scode.isEmpty() || sxh.isEmpty()) {
                return false;
            }
            Map<String, String> payload = new LinkedHashMap<>();
            payload.put("encoded", encodePortal(studentId, password, scode, sxh));
            payload.put("userAccount", "");
            payload.put("userPassword", "");
            logs.add("正在通过官网登录口提交登录信息 ...");
            String html = post("/Logon.do?method=logon", payload);
            if (html == null || html.isEmpty()) {
                return false;
            }
            // 失败时停留在门户登录页；被强制改密时同样视为本路径不可用
            return !isPortalLoginPage(html) && !isForceChangePasswordPage(html);
        } catch (Exception e) {
            logs.add("官网登录口不可用，改用选课登录口");
            return false;
        }
    }
    /**
     * 判定是否为「强制修改密码」页面。
     *
     * <p>教务系统在账号使用初始密码 / 密码到期时，会把登录后的业务请求重定向到改密页
     * （表单 action 为 /jsxsd/grsz/grsz_xgmm_beg.do）。此时会话其实已建立，但课表等
     * 业务页面一律取不到数据，若不识别就会误报成「解析不出课表」。</p>
     */
    public static boolean isForceChangePasswordPage(String html) {
        if (html == null || html.isEmpty()) {
            return false;
        }
        return html.contains(FORCE_CHANGE_PWD_MARKER)
                || (html.contains("确认新密码") && html.contains("修改密码"));
    }

    /** 拉取并解析课表。term 为空表示教务系统当前学期。 */
    public TimetableResult fetchTimetable(String term) {
        logs.add("正在读取课表数据 ...");
        String html;
        try {
            html = openKbPage(term);
        } catch (JwglException e) {
            throw e;
        } catch (Exception e) {
            throw new JwglException("获取课表失败：" + e.getMessage(), e);
        }
        this.lastPage = html;
        if (isForceChangePasswordPage(html)) {
            loggedIn = false;
            throw new LoginException(FORCE_CHANGE_PWD_MSG);
        }
        if (isLoginPage(html)) {
            loggedIn = false;
            throw new LoginException("登录状态已失效，请重新登录");
        }
        TimetableResult result = TimetableParser.parseHtml(html);
        if ((result.courses == null || result.courses.isEmpty())
                && term != null && !term.isEmpty()) {
            // 指定学期无课表（如学期已切换、旧学期数据被清理）：回退到教务系统当前学期重试
            logs.add("学期 " + term + " 未解析出课程，回退到当前学期重试 ...");
            term = null;
            html = openKbPage(null);
            this.lastPage = html;
            if (isForceChangePasswordPage(html)) {
                loggedIn = false;
                throw new LoginException(FORCE_CHANGE_PWD_MSG);
            }
            if (isLoginPage(html)) {
                loggedIn = false;
                throw new LoginException("登录状态已失效，请重新登录");
            }
            result = TimetableParser.parseHtml(html);
        }
        if (result.courses == null || result.courses.isEmpty()) {
            String detail = (result.meta == null || result.meta.error == null) ? "" : result.meta.error;
            throw new JwglException("未能在课表页面中识别出课程数据"
                    + (detail.isEmpty() ? "（可能该学期无课表，或教务系统页面结构有变）" : "（" + detail + "）"));
        }
        result.terms = TimetableParser.parseTerms(html);
        if (term == null || term.isEmpty()) {
            String active = TimetableParser.parseActiveTerm(html);
            if (!active.isEmpty()) {
                result.term = active;
            } else if (!result.terms.isEmpty()) {
                result.term = result.terms.get(0).value;
            }
        } else {
            result.term = term;
        }
        logs.add("课表读取完成，共 " + result.courses.size() + " 条课程记录");
        return result;
    }

    // ------------------------------------------------------------------ //
    // 考试安排
    // ------------------------------------------------------------------ //

    /**
     * 考试安排查询入口候选。实测教务系统为强智 jsxsd（页面版权：湖南强智科技），
     * 考试安排查询表单页为 {@code /jsxsd/xsks/xsksap_query}（表单提交到 xsksap_list 返回结果表）；
     * 其余为正方 jsxsd 常见入口，作兼容兜底；若均无数据，再从教务主框架页菜单里发现链接。
     */
    private static final String[] EXAM_CANDIDATES = {
            "/jsxsd/xsks/xsksap_query",
            "/jsxsd/kwgl/kscx_cxXsksxxIndex.do",
            "/jsxsd/kwgl/kscx_cxXsksxxIndex.html",
            "/jsxsd/kwgl/kscx_cxXsksxx.do",
            "/jsxsd/kwgl/kscx_cxXsksxx_list.do",
    };

    private static final Pattern URL_IN_SCRIPT_RE = Pattern.compile(
            "['\"]([^'\"]*?(?:kscx|kwgl|xsks)[^'\"]*?(\\.do|\\.html|\\.jsp)[^'\"]*)['\"]",
            Pattern.CASE_INSENSITIVE);

    /**
     * 拉取并解析当前学生的考试安排。
     *
     * @param term 学期编号（xnxq01id，如 2025-2026-1）；为空表示使用教务页面默认学期
     */
    public ExamResult fetchExams(String term) {
        logs.add("正在查询考试安排 ...");
        LinkedHashSet<String> paths = new LinkedHashSet<>();
        for (String c : EXAM_CANDIDATES) {
            paths.add(c);
        }
        paths.addAll(discoverExamLinks());

        ExamResult best = null;
        String lastError = "";
        for (String path : paths) {
            try {
                String html = get(path, null);
                html = assertUsablePage(html);
                ExamResult r = tryExamPage(html, path, term, 0);
                if (r == null) {
                    continue;
                }
                if (!r.exams.isEmpty()) {
                    finalizeExamResult(r, term);
                    logs.add("考试安排读取完成，共 " + r.exams.size() + " 场考试");
                    return r;
                }
                if (best == null) {
                    best = r;
                }
            } catch (LoginException e) {
                throw e;
            } catch (Exception e) {
                lastError = e.getMessage() == null ? e.toString() : e.getMessage();
            }
        }
        if (best != null) {
            finalizeExamResult(best, term);
            logs.add(best.message == null ? "暂无考试安排" : best.message);
            return best;
        }
        throw new JwglException("查询考试安排失败："
                + (lastError.isEmpty() ? "未在教务系统中找到考试查询入口" : lastError));
    }

    /** 校验页面仍是登录后的业务页面，返回原页面（非登录/改密页）。 */
    private String assertUsablePage(String html) {
        if (isForceChangePasswordPage(html)) {
            loggedIn = false;
            throw new LoginException(FORCE_CHANGE_PWD_MSG);
        }
        if (isLoginPage(html)) {
            loggedIn = false;
            throw new LoginException("登录状态已失效，请重新登录");
        }
        return html;
    }

    private void finalizeExamResult(ExamResult r, String term) {
        r.term = term == null ? "" : term;
        if ((r.termLabel == null || r.termLabel.isEmpty()) && term != null && !term.isEmpty()) {
            r.termLabel = term;
        }
        if ((r.message == null || r.message.isEmpty()) && r.exams.isEmpty()) {
            r.message = "当前学期暂无考试安排（教务尚未发布或本学期无集中考试）";
        }
    }

    /** 页面是否像考试查询页：包含「考试」并且带表格或查询表单。 */
    private boolean looksLikeExamPage(String html) {
        if (html == null || html.isEmpty()) {
            return false;
        }
        if (!html.contains("考试")) {
            return false;
        }
        return html.contains("<table") || html.contains("<form") || html.contains("kscx") || html.contains("kwgl");
    }

    /**
     * 解析考试页；若只是查询表单（尚未提交），自动填好学期并提交一次后再解析。
     */
    private ExamResult tryExamPage(String html, String path, String term, int depth) {
        if (!looksLikeExamPage(html)) {
            return null;
        }
        ExamResult r = ExamParser.parseHtml(html);
        if (!r.exams.isEmpty()) {
            return r;
        }
        if (depth >= 1) {
            return r;
        }
        Document doc;
        try {
            doc = Jsoup.parse(html);
        } catch (Exception e) {
            return r;
        }
        Element form = pickExamForm(doc);
        if (form == null) {
            return r;
        }
        Map<String, String> fields = collectFormFields(form, term);
        String action = form.attr("action");
        String target;
        try {
            if (action == null || action.trim().isEmpty()) {
                target = path;
            } else {
                String a = action.trim();
                target = a.startsWith("http") ? a : new URL(new URL(base + "/jsxsd/"), a).toString();
            }
        } catch (Exception e) {
            target = path;
        }
        String method = form.attr("method");
        String html2;
        try {
            if ("post".equalsIgnoreCase(method)) {
                html2 = post(target, fields);
            } else {
                html2 = get(target, fields);
            }
        } catch (Exception e) {
            return r;
        }
        html2 = assertUsablePage(html2);
        this.lastPage = html2;
        ExamResult r2 = tryExamPage(html2, target, term, depth + 1);
        return r2 != null ? r2 : r;
    }

    /** 挑选考试查询表单：优先 action/文本含考试关键字或学期下拉框的表单。 */
    private Element pickExamForm(Document doc) {
        Elements forms = doc.select("form");
        if (forms.isEmpty()) {
            return null;
        }
        for (Element form : forms) {
            String hint = (form.attr("action") + " " + form.attr("id") + " " + form.attr("name")).toLowerCase();
            if (hint.contains("kscx") || hint.contains("kwgl") || hint.contains("xsks")) {
                return form;
            }
        }
        for (Element form : forms) {
            if (form.text().contains("考试") || form.select("select[name*=xnxq]").size() > 0) {
                return form;
            }
        }
        return forms.first();
    }

    /** 采集表单全部字段；学期类下拉框优先选中 term 对应项。 */
    private Map<String, String> collectFormFields(Element form, String term) {
        Map<String, String> fields = new LinkedHashMap<>();
        for (Element input : form.select("input[name]")) {
            String type = input.attr("type").toLowerCase();
            String name = input.attr("name");
            if (name.isEmpty() || input.hasAttr("disabled")) {
                continue;
            }
            if ("submit".equals(type) || "button".equals(type) || "image".equals(type)
                    || "reset".equals(type) || "file".equals(type)) {
                continue;
            }
            if (("checkbox".equals(type) || "radio".equals(type)) && !input.hasAttr("checked")) {
                continue;
            }
            fields.put(name, input.attr("value"));
        }
        boolean hasTermField = false;
        for (Element select : form.select("select[name]")) {
            String name = select.attr("name");
            if (select.hasAttr("disabled")) {
                continue;
            }
            Elements options = select.select("option");
            if (options.isEmpty()) {
                continue;
            }
            String lower = name.toLowerCase();
            boolean termField = lower.contains("xnxq") || lower.contains("xqid") || lower.contains("kksj")
                    || lower.contains("term") || lower.equals("xq") || lower.contains("xqlb");
            if (termField) {
                hasTermField = true;
            }
            String chosen = null;
            if (term != null && !term.isEmpty() && termField) {
                // 1) 选项值完全等于学期编号
                for (Element opt : options) {
                    if (term.equals(opt.attr("value").trim())) {
                        chosen = opt.attr("value");
                        break;
                    }
                }
                // 2) 选项文本包含学期编号（如「2025-2026学年第一学期」）
                if (chosen == null) {
                    for (Element opt : options) {
                        if (opt.text().replace(" ", "").contains(term.replace(" ", ""))) {
                            chosen = opt.attr("value");
                            break;
                        }
                    }
                }
            }
            if (chosen == null) {
                Element selected = select.select("option[selected]").first();
                if (selected == null) {
                    selected = options.first();
                }
                chosen = selected.attr("value");
            }
            fields.put(name, chosen == null ? "" : chosen);
        }
        for (Element ta : form.select("textarea[name]")) {
            fields.put(ta.attr("name"), ta.text());
        }
        if (term != null && !term.isEmpty() && !hasTermField) {
            fields.put("xnxq01id", term);
        }
        return fields;
    }

    /** 从教务主框架页/菜单里发现考试查询入口链接。 */
    private List<String> discoverExamLinks() {
        List<String> out = new ArrayList<>();
        String[] pages = {
                "/jsxsd/framework/xsMain_new.jsp?t1=1",
                "/jsxsd/framework/xsMain.jsp",
                "/jsxsd/framework/main.jsp",
        };
        for (String p : pages) {
            try {
                String html = get(p, null);
                if (html == null || html.isEmpty() || isLoginPage(html) || isForceChangePasswordPage(html)) {
                    continue;
                }
                Document doc = Jsoup.parse(html);
                for (Element el : doc.select("a[href], [onclick]")) {
                    String text = el.text();
                    String href = el.attr("href");
                    String onclick = el.attr("onclick");
                    String hay = (text + " " + href + " " + onclick).toLowerCase();
                    boolean examText = text.contains("考试") && !text.contains("成绩")
                            && !text.contains("等级") && !text.contains("社会");
                    if (!examText && !hay.contains("kscx") && !hay.contains("kwgl") && !hay.contains("xsks")) {
                        continue;
                    }
                    String url = extractExamUrl(href, onclick);
                    if (url != null && !out.contains(url)) {
                        out.add(url);
                    }
                }
            } catch (Exception ignored) {
                // 菜单页不可用时继续尝试其它候选入口
            }
        }
        return out;
    }

    private String extractExamUrl(String href, String onclick) {
        String h = href == null ? "" : href.trim();
        if (h.startsWith("/") || h.startsWith("http")) {
            return h;
        }
        String src = onClickText(onclick);
        if (src.isEmpty()) {
            return null;
        }
        Matcher m = URL_IN_SCRIPT_RE.matcher(src);
        if (m.find()) {
            String u = m.group(1);
            if (u.startsWith("http") || u.startsWith("/")) {
                return u;
            }
            return "/jsxsd/" + (u.startsWith("jsxsd/") ? u.substring(6) : u);
        }
        return null;
    }

    private String onClickText(String onclick) {
        return onclick == null ? "" : onclick;
    }
}
