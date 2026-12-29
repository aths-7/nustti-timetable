package edu.nustti.timetable.edu;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * 按「宿舍号」定位完美校园云支付网关里的房间：房间树（校区 → 楼栋 → 楼层 → 房间）由网关逐级返回，
 * 这里负责列出楼栋、按房间号匹配房间并产出 {@code roomverify}。
 */
public final class RoomFinder {

    private RoomFinder() {
    }

    public static class Building {
        public String areaId = "";
        public String areaName = "";
        public String buildId = "";
        public String buildName = "";

        public String label() {
            if (areaName == null || areaName.isEmpty() || areaName.equals("主分区")) {
                return buildName;
            }
            return areaName + " · " + buildName;
        }

        /** 楼栋名里的首个数字（如「5号楼」→ 5），没有则返回空串。 */
        public String number() {
            return firstDigits(buildName);
        }
    }

    public static class FoundRoom {
        public String verify = "";
        public String label = "";
        public String buildName = "";
        public String roomName = "";
    }

    /** 列出全部校区下的楼栋。 */
    public static List<Building> listBuildings(ElectricityClient client) throws Exception {
        List<Building> out = new ArrayList<>();
        List<ElectricityClient.Room> areas = client.rooms(1, "0", "0", "0");
        for (ElectricityClient.Room area : areas) {
            List<ElectricityClient.Room> builds = client.rooms(2, area.id, "0", "0");
            for (ElectricityClient.Room b : builds) {
                Building item = new Building();
                item.areaId = area.id;
                item.areaName = area.name;
                item.buildId = b.id;
                item.buildName = b.name;
                out.add(item);
            }
        }
        return out;
    }

    /**
     * 在某栋楼里按房间号查找房间（遍历该楼各层的房间列表）。
     *
     * @param roomNo 用户输入的房间号（如 616，可含字母）
     */
    public static List<FoundRoom> findRooms(ElectricityClient client, Building building, String roomNo)
            throws Exception {
        List<FoundRoom> out = new ArrayList<>();
        String target = normalizeRoomNo(roomNo);
        if (target.isEmpty()) {
            return out;
        }
        List<ElectricityClient.Room> floors = client.rooms(3, building.areaId, building.buildId, "0");
        for (ElectricityClient.Room floor : floors) {
            List<ElectricityClient.Room> rooms = client.rooms(4, building.areaId, building.buildId, floor.id);
            for (ElectricityClient.Room r : rooms) {
                if (matches(r.name, r.id, target)) {
                    FoundRoom fr = new FoundRoom();
                    fr.verify = r.id;
                    fr.roomName = r.name;
                    fr.buildName = building.buildName;
                    fr.label = building.label() + " " + r.name;
                    // 同一房间可能在树里重复出现，去重
                    boolean dup = false;
                    for (FoundRoom e : out) {
                        if (e.verify.equals(fr.verify)) {
                            dup = true;
                            break;
                        }
                    }
                    if (!dup) {
                        out.add(fr);
                    }
                }
            }
        }
        return out;
    }

    /** 从用户输入中提取楼栋号（如「5号楼616」「5-616」「5#616」「5栋616」→ "5"），没有则返回空串。 */
    public static String extractBuildingHint(String input) {
        String s = normalize(input);
        // 「5号楼616」「5栋616」「5#616」「5幢616」「5公寓616」
        java.util.regex.Matcher m = java.util.regex.Pattern
                .compile("^(\\d{1,3})(?:号)?(?:楼|栋|幢|舍|公寓|#|-|－)")
                .matcher(s);
        if (m.find()) {
            return m.group(1);
        }
        return "";
    }

    /** 提取房间号：输入的最后一段数字/字母组合（如「5号楼616」→ "616"，「A516」→ "A516"）。 */
    public static String extractRoomNo(String input) {
        String s = normalize(input);
        java.util.regex.Matcher m = java.util.regex.Pattern
                .compile("[A-Za-z]?\\d{2,5}[A-Za-z]?")
                .matcher(s);
        String last = "";
        while (m.find()) {
            last = m.group();
        }
        if (!last.isEmpty()) {
            return last;
        }
        // 退路：取全部数字
        return firstDigits(s);
    }

    /** 在楼栋列表中挑出与楼栋号匹配的候选（名称里的数字等于楼栋号）。 */
    public static List<Building> matchBuildings(List<Building> all, String buildingHint) {
        List<Building> out = new ArrayList<>();
        if (buildingHint == null || buildingHint.isEmpty()) {
            return out;
        }
        String hint = stripLeadingZeros(buildingHint);
        for (Building b : all) {
            String num = stripLeadingZeros(b.number());
            if (!num.isEmpty() && num.equals(hint)) {
                out.add(b);
            }
        }
        return out;
    }

    private static boolean matches(String roomName, String roomId, String target) {
        String name = normalize(roomName);
        String t = target.toLowerCase(Locale.ROOT);
        if (name.equals(t)) {
            return true;
        }
        // 名称取末尾数字段比较（「1号楼616宿舍」也能命中 616）
        String nameDigits = lastDigits(name);
        if (!nameDigits.isEmpty() && stripLeadingZeros(nameDigits).equals(stripLeadingZeros(t))) {
            return true;
        }
        if (!nameDigits.isEmpty() && stripLeadingZeros(nameDigits).equals(leadingNumber(t))) {
            return true;
        }
        // 兜底：id 末尾数字匹配
        String idDigits = lastDigits(normalize(roomId));
        return !idDigits.isEmpty() && idDigits.endsWith(stripLeadingZeros(t));
    }

    private static String normalize(String s) {
        if (s == null) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c >= '０' && c <= '９') {
                c = (char) (c - '０' + '0');
            } else if (c >= 'Ａ' && c <= 'Ｚ') {
                c = (char) (c - 'Ａ' + 'A');
            } else if (c >= 'ａ' && c <= 'ｚ') {
                c = (char) (c - 'ａ' + 'a');
            }
            if (c == ' ' || c == '\t' || c == '\u3000') {
                continue;
            }
            sb.append(c);
        }
        return sb.toString();
    }

    private static String normalizeRoomNo(String roomNo) {
        return normalize(roomNo);
    }

    private static String firstDigits(String s) {
        if (s == null) {
            return "";
        }
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("\\d+").matcher(normalize(s));
        return m.find() ? m.group() : "";
    }

    private static String lastDigits(String s) {
        if (s == null) {
            return "";
        }
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("(\\d+)(?!.*\\d)").matcher(normalize(s));
        return m.find() ? m.group(1) : "";
    }

    private static String leadingNumber(String token) {
        String d = firstDigits(token);
        return d;
    }

    private static String stripLeadingZeros(String s) {
        if (s == null) {
            return "";
        }
        String out = s.replaceFirst("^0+", "");
        return out.isEmpty() && !s.isEmpty() ? "0" : out;
    }
}
