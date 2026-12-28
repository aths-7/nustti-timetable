package edu.nustti.timetable.edu;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.net.URL;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

import edu.nustti.timetable.data.SessionStore;

/**
 * 宿舍电费查询客户端：对接完美校园「云支付」小程序网关（免登录）。
 *
 * <p>接口事实（逆向自完美校园 H5 缴费页，多个开源项目已验证）：</p>
 * <pre>
 * 网关   POST {cloudpaygateway}/paygateway/smallpaygateway/trade
 * 请求体 {"method":"...","bizcontent":"{...}","timestamp":"yy-MM-dd HH:mm:ss","sourceId":2}
 * 房间树 samllProgramGetRoom  + biz{schoolno,optype,payproid,areaid,buildid,unitid,levelid,businesstype,idserial}
 *        optype: 1 校区 / 2 楼栋 / 3 楼层 / 4 房间
 * 电量   samllProgramGetRoomState + biz{payproid,schoolcode,roomverify,businesstype}
 * 返回   {"returncode":"SUCCESS","businessData":...}
 * </pre>
 *
 * <p>该接口不校验完美校园登录态，只需要「学校代码 + 电费缴费项目 ID + 房间标识」三个参数，
 * 因此无需在 App 内保存完美校园账号密码，也不会过期。参数由用户首次通过「缴费页链接」识别或手动填写后保存在本机。</p>
 */
public class ElectricityClient {

    private static final String GATEWAY_PATH = "/paygateway/smallpaygateway/trade";
    private static final String UA =
            "Mozilla/5.0 (Linux; Android 12; 24031PN0DC Build/V417IR; wv) AppleWebKit/537.36 "
                    + "(KHTML, like Gecko) Version/4.0 Chrome/110.0.5481.154 Safari/537.36 "
                    + "Wanxiao/5.8.9 Wmxy/5.8.27";

    /** 网关业务错误（参数不对 / 项目不存在 / 房间无效等）。 */
    public static class ApiException extends Exception {
        public ApiException(String message) {
            super(message);
        }
    }

    /** 房间树节点：id 为下一级查询要传的标识（房间层即 roomverify）。 */
    public static class Room {
        public final String id;
        public final String name;

        public Room(String id, String name) {
            this.id = id == null ? "" : id;
            this.name = name == null ? "" : name;
        }

        @Override
        public String toString() {
            return name.isEmpty() ? id : name;
        }
    }

    /** 剩余电量读数。 */
    public static class State {
        public final String quantity;
        public final String unit;
        public final String description;

        public State(String quantity, String unit, String description) {
            this.quantity = quantity == null ? "" : quantity;
            this.unit = unit == null ? "" : unit;
            this.description = description == null ? "" : description;
        }

        /** 剩余电量数值；非数字返回 Float.NaN。 */
        public float quantityValue() {
            try {
                return Float.parseFloat(quantity.trim());
            } catch (Exception e) {
                return Float.NaN;
            }
        }
    }

    /** 从完美校园缴费页链接解析出的配置。 */
    public static class PayLinkInfo {
        public String schoolcode = "";
        public String payproid = "";
        public String businesstype = SessionStore.DEFAULT_ELEC_BIZ;
        public String payproname = "";
        public String apiUrl = SessionStore.DEFAULT_ELEC_API;

        public boolean isValid() {
            return !schoolcode.isEmpty() && !payproid.isEmpty();
        }
    }

    private final String apiUrl;
    private final String schoolCode;
    private final String payProId;
    private final String bizType;
    private String roomVerify = "";

    public ElectricityClient(String apiUrl, String schoolCode, String payProId, String bizType) {
        this.apiUrl = apiUrl == null || apiUrl.trim().isEmpty() ? SessionStore.DEFAULT_ELEC_API : apiUrl.trim();
        this.schoolCode = schoolCode == null ? "" : schoolCode.trim();
        this.payProId = payProId == null ? "" : payProId.trim();
        this.bizType = bizType == null || bizType.trim().isEmpty() ? SessionStore.DEFAULT_ELEC_BIZ : bizType.trim();
    }

    /** 按本地配置构造客户端。 */
    public static ElectricityClient from(SessionStore store) {
        return new ElectricityClient(store.getElecApiUrl(), store.getElecSchoolCode(),
                store.getElecPayProId(), store.getElecBizType());
    }

    /**
     * 查询房间树某一层。
     *
     * @param optype 1 校区 / 2 楼栋 / 3 楼层 / 4 房间
     */
    public List<Room> rooms(int optype, String areaId, String buildId, String levelId) throws Exception {
        JSONObject biz = new JSONObject();
        biz.put("schoolno", schoolCode);
        biz.put("optype", optype);
        biz.put("payproid", payProId);
        biz.put("areaid", areaId == null ? "0" : areaId);
        biz.put("buildid", buildId == null ? "0" : buildId);
        biz.put("unitid", "0");
        biz.put("levelid", levelId == null ? "0" : levelId);
        biz.put("businesstype", bizType);
        biz.put("idserial", "");
        JSONObject resp = call(apiUrl, "samllProgramGetRoom", biz);
        Object data = resp.opt("businessData");
        JSONArray arr = null;
        if (data instanceof JSONArray) {
            arr = (JSONArray) data;
        } else if (data instanceof JSONObject) {
            JSONObject obj = (JSONObject) data;
            if (obj.opt("list") instanceof JSONArray) {
                arr = obj.optJSONArray("list");
            }
        }
        List<Room> list = new ArrayList<>();
        if (arr != null) {
            for (int i = 0; i < arr.length(); i++) {
                JSONObject item = arr.optJSONObject(i);
                if (item == null) {
                    continue;
                }
                String id = firstNonEmpty(item, "id", "areaid", "buildid", "unitid", "levelid", "roomid");
                String name = firstNonEmpty(item, "name", "areaname", "buildname", "unitname", "levelname", "roomname");
                if (!id.isEmpty()) {
                    list.add(new Room(id, name));
                }
            }
        }
        return list;
    }

    /** 查询当前配置房间的剩余电量。 */
    public State roomState() throws Exception {
        if (!hasText(schoolCode) || !hasText(payProId)) {
            throw new ApiException("尚未配置学校代码与电费缴费项目");
        }
        JSONObject biz = new JSONObject();
        biz.put("payproid", payProId);
        biz.put("schoolcode", schoolCode);
        biz.put("roomverify", roomVerify);
        biz.put("businesstype", bizType);
        JSONObject resp = call(apiUrl, "samllProgramGetRoomState", biz);
        Object data = resp.opt("businessData");
        if (!(data instanceof JSONObject)) {
            throw new ApiException("网关未返回电量数据");
        }
        JSONObject obj = (JSONObject) data;
        return new State(firstNonEmpty(obj, "quantity"),
                firstNonEmpty(obj, "quantityunit"),
                firstNonEmpty(obj, "description"));
    }

    /** 设置查询的房间标识（如 1-1--1-101），返回自身方便链式调用。 */
    public ElectricityClient withRoom(String roomVerify) {
        this.roomVerify = roomVerify == null ? "" : roomVerify.trim();
        return this;
    }

    // ------------------------------------------------------------------ //
    // 网关调用
    // ------------------------------------------------------------------ //

    private static JSONObject call(String apiUrl, String method, JSONObject biz) throws Exception {
        String base = apiUrl;
        int idx = base.indexOf("/paygateway");
        if (idx > 0) {
            base = base.substring(0, idx);
        }
        JSONObject payload = new JSONObject();
        payload.put("method", method);
        payload.put("bizcontent", biz.toString());
        payload.put("timestamp", new SimpleDateFormat("yy-MM-dd HH:mm:ss", Locale.CHINA).format(new Date()));
        payload.put("sourceId", 2);
        byte[] body = payload.toString().getBytes(StandardCharsets.UTF_8);

        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL(apiUrl).openConnection();
            conn.setRequestMethod("POST");
            conn.setConnectTimeout(15000);
            conn.setReadTimeout(20000);
            conn.setDoOutput(true);
            conn.setRequestProperty("Content-Type", "application/json; charset=UTF-8");
            conn.setRequestProperty("Origin", base);
            conn.setRequestProperty("Referer", base + "/pay/index.html");
            conn.setRequestProperty("User-Agent", UA);
            conn.setFixedLengthStreamingMode(body.length);
            OutputStream out = conn.getOutputStream();
            out.write(body);
            out.flush();
            out.close();
            int code = conn.getResponseCode();
            InputStream in = code >= 400 ? conn.getErrorStream() : conn.getInputStream();
            String raw = decode(readAll(in));
            JSONObject resp;
            try {
                resp = new JSONObject(raw);
            } catch (Exception e) {
                throw new ApiException("网关返回了非 JSON 内容（HTTP " + code + "）");
            }
            String returncode = resp.optString("returncode", "");
            if (!"SUCCESS".equalsIgnoreCase(returncode)) {
                String msg = resp.optString("returnmsg", "");
                if (msg.isEmpty() || "null".equals(msg)) {
                    msg = resp.optString("subMsg", "接口返回失败");
                }
                throw new ApiException(msg);
            }
            return resp;
        } catch (ApiException e) {
            throw e;
        } catch (Exception e) {
            throw new ApiException("无法连接完美校园网关：" + e.getMessage());
        } finally {
            if (conn != null) {
                conn.disconnect();
            }
        }
    }

    private static byte[] readAll(InputStream in) throws Exception {
        if (in == null) {
            return new byte[0];
        }
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        byte[] chunk = new byte[4096];
        int n;
        while ((n = in.read(chunk)) > 0) {
            buffer.write(chunk, 0, n);
        }
        in.close();
        return buffer.toByteArray();
    }

    private static String decode(byte[] raw) {
        return new String(raw, StandardCharsets.UTF_8);
    }

    // ------------------------------------------------------------------ //
    // 缴费页链接解析
    // ------------------------------------------------------------------ //

    /**
     * 解析完美校园 H5 缴费页链接，例如：
     * {@code https://cloudpaygateway.17wanxiao.com/pay/index.html?customerId=1234#/billDetail?item={"id":"5678","flag":"2","payproname":"用电支出"}}
     * 其中 customerId → schoolcode，item.id → payproid，item.flag → businesstype。
     */
    public static PayLinkInfo parsePayLink(String link) {
        PayLinkInfo info = new PayLinkInfo();
        if (link == null) {
            return info;
        }
        String url = link.trim();
        // 只接受 http/https 链接
        if (!url.startsWith("http://") && !url.startsWith("https://")) {
            int at = url.indexOf("http://");
            int at2 = url.indexOf("https://");
            int start = at >= 0 ? at : (at2 >= 0 ? at2 : -1);
            if (start < 0) {
                return info;
            }
            url = url.substring(start);
        }
        String basePart = url;
        String fragment = "";
        int hash = url.indexOf('#');
        if (hash >= 0) {
            basePart = url.substring(0, hash);
            fragment = url.substring(hash + 1);
        }
        try {
            URI uri = new URI(basePart);
            String scheme = uri.getScheme() == null ? "https" : uri.getScheme();
            String host = uri.getHost();
            if (host == null || host.isEmpty()) {
                return info;
            }
            int port = uri.getPort();
            String netloc = port > 0 ? host + ":" + port : host;
            info.apiUrl = scheme + "://" + netloc + GATEWAY_PATH;
            String query = uri.getRawQuery();
            if (query != null) {
                for (String pair : query.split("&")) {
                    int eq = pair.indexOf('=');
                    if (eq <= 0) {
                        continue;
                    }
                    String k = URLDecoder.decode(pair.substring(0, eq), "UTF-8");
                    String v = URLDecoder.decode(pair.substring(eq + 1), "UTF-8");
                    if (k.equalsIgnoreCase("customerId") || k.equalsIgnoreCase("customercode")
                            || k.equalsIgnoreCase("schoolcode") || k.equalsIgnoreCase("schoolCode")) {
                        if (info.schoolcode.isEmpty()) {
                            info.schoolcode = v.trim();
                        }
                    }
                }
            }
        } catch (Exception e) {
            return info;
        }
        // 解析 #/billDetail?item=... 中的 item JSON
        parseItemFromFragment(fragment, info);
        if (!info.isValid()) {
            // 兜底：URL 整体里找 item= 参数
            parseItemFromFragment(url, info);
        }
        return info;
    }

    private static void parseItemFromFragment(String fragment, PayLinkInfo info) {
        if (fragment == null || fragment.isEmpty()) {
            return;
        }
        String q = fragment;
        int qm = fragment.indexOf('?');
        if (qm >= 0) {
            q = fragment.substring(qm + 1);
        }
        JSONObject item = null;
        for (String pair : q.split("&")) {
            int eq = pair.indexOf('=');
            if (eq <= 0) {
                continue;
            }
            String k = pair.substring(0, eq);
            if (!"item".equals(k)) {
                continue;
            }
            String raw = pair.substring(eq + 1);
            for (int pass = 0; pass < 2 && item == null; pass++) {
                try {
                    String decoded = pass == 0 ? URLDecoder.decode(raw, "UTF-8") : raw;
                    item = new JSONObject(decoded);
                } catch (Exception ignored) {
                    // 尝试原始串 / 解码串
                }
            }
            if (item != null) {
                break;
            }
        }
        if (item == null) {
            return;
        }
        String id = item.optString("id", "").trim();
        String flag = item.optString("flag", "").trim();
        String name = item.optString("payproname", "").trim();
        if (!id.isEmpty()) {
            info.payproid = id;
        }
        if (!flag.isEmpty()) {
            info.businesstype = flag;
        }
        if (!name.isEmpty()) {
            info.payproname = name;
        }
    }

    private static String firstNonEmpty(JSONObject obj, String... keys) {
        for (String k : keys) {
            if (!obj.has(k) || obj.isNull(k)) {
                continue;
            }
            String v = obj.optString(k, "").trim();
            if (!v.isEmpty() && !"null".equals(v)) {
                return v;
            }
        }
        return "";
    }

    private static boolean hasText(String s) {
        return s != null && !s.trim().isEmpty();
    }
}
