package edu.nustti.timetable.ui;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.DialogInterface;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AlertDialog;
import androidx.fragment.app.Fragment;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.List;
import java.util.Locale;

import edu.nustti.timetable.R;
import edu.nustti.timetable.api.Async;
import edu.nustti.timetable.data.ElectricityUsage;
import edu.nustti.timetable.data.SessionStore;
import edu.nustti.timetable.edu.ElectricityClient;
import edu.nustti.timetable.edu.RoomFinder;

/**
 * 电费页签（底部栏第 3 项，与整周 / 今日 / 设置同一层级的 ViewPager 页面）：
 * 输入宿舍号查询剩余电量，并按近 7 天平均用量估算「还能用多久」。
 *
 * <p>完美校园学校参数（schoolcode / payproid）首次粘贴一次「缴电费 / 用电支出」链接识别（或手动填写）；
 * 之后只需输入宿舍号（如 5号楼616），App 在网关楼栋树里定位一次房间并缓存，同时把每次读数记入本机采样历史。</p>
 */
public class ElectricityFragment extends Fragment {

    private SessionStore store;

    private TextView tvQuantity, tvUnit, tvRoom, tvUpdated, tvElecHint;
    private TextView tvPredict, tvPredictDetail;
    private TextView tvQueryStatus, tvSetupStatus, btnRefreshState, btnResetSchool, btnToggleManual;
    private LinearLayout cardSetup, manualBox;
    private EditText etRoomNo, etPayLink, etSchoolCode, etPayProId;
    private Button btnQuery;

    private boolean refreshing;
    private boolean locating;
    private boolean firstHintShown;
    private Toast toast;

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container,
                             @Nullable Bundle savedInstanceState) {
        return inflater.inflate(R.layout.fragment_electricity, container, false);
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);
        store = new SessionStore(requireContext());

        tvQuantity = view.findViewById(R.id.tvQuantity);
        tvUnit = view.findViewById(R.id.tvUnit);
        tvRoom = view.findViewById(R.id.tvRoom);
        tvUpdated = view.findViewById(R.id.tvUpdated);
        tvElecHint = view.findViewById(R.id.tvElecHint);
        tvPredict = view.findViewById(R.id.tvPredict);
        tvPredictDetail = view.findViewById(R.id.tvPredictDetail);
        tvQueryStatus = view.findViewById(R.id.tvQueryStatus);
        tvSetupStatus = view.findViewById(R.id.tvSetupStatus);
        btnRefreshState = view.findViewById(R.id.btnRefreshState);
        btnResetSchool = view.findViewById(R.id.btnResetSchool);
        btnToggleManual = view.findViewById(R.id.btnToggleManual);
        btnQuery = view.findViewById(R.id.btnQuery);
        cardSetup = view.findViewById(R.id.cardSetup);
        manualBox = view.findViewById(R.id.manualBox);
        etRoomNo = view.findViewById(R.id.etRoomNo);
        etPayLink = view.findViewById(R.id.etPayLink);
        etSchoolCode = view.findViewById(R.id.etSchoolCode);
        etPayProId = view.findViewById(R.id.etPayProId);

        btnRefreshState.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (store.hasElecRoom()) {
                    refreshState(true);
                } else {
                    tip("请先输入宿舍号并点「查询」");
                }
            }
        });
        btnQuery.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                onQueryClicked();
            }
        });
        view.findViewById(R.id.btnParseLink).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                parseLinkAndSave();
            }
        });
        view.findViewById(R.id.btnManualSave).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                saveManual();
            }
        });
        btnToggleManual.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                boolean show = manualBox.getVisibility() != View.VISIBLE;
                manualBox.setVisibility(show ? View.VISIBLE : View.GONE);
                btnToggleManual.setText(show ? "手动填写学校代码 / 项目 ID ▴" : "手动填写学校代码 / 项目 ID ▾");
            }
        });
        btnResetSchool.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                confirmReset();
            }
        });

        etSchoolCode.setText(store.getElecSchoolCode());
        etPayProId.setText(store.getElecPayProId());
        etRoomNo.setText(store.getElecRoomInput());
        updateSetupVisibility();
        renderState();
        prefillFromClipboard();
    }

    @Override
    public void onResume() {
        super.onResume();
        if (!uiReady()) {
            return;
        }
        renderState();
        updateSetupVisibility();
        if (store.hasElecRoom()) {
            // 切到电费页签时静默刷新一次并追加采样点
            refreshState(false);
        } else if (!store.hasElecSchool() && !firstHintShown) {
            firstHintShown = true;
            setQueryStatus("首次使用：先完成下方「连接完美校园（只需一次）」的链接识别，之后只需输入宿舍号即可查询");
        }
    }

    private boolean uiReady() {
        return isAdded() && getView() != null && tvQuantity != null;
    }

    // ------------------------------------------------------------------ //
    // 宿舍号查询主流程
    // ------------------------------------------------------------------ //

    private void onQueryClicked() {
        String input = etRoomNo.getText() == null ? "" : etRoomNo.getText().toString().trim();
        if (input.isEmpty()) {
            tip("请输入宿舍号，例如 5号楼616");
            return;
        }
        if (!store.hasElecSchool()) {
            cardSetup.setVisibility(View.VISIBLE);
            setQueryStatus("请先完成下方「连接完美校园（只需一次）」的链接识别，之后只需输入宿舍号");
            tip("请先完成完美校园链接识别（只需一次）");
            return;
        }
        if (refreshing || locating) {
            return;
        }
        if (store.hasElecRoom() && sameInput(input, store.getElecRoomInput())) {
            setQueryStatus("正在查询 " + (store.getElecRoomLabel().isEmpty() ? input : store.getElecRoomLabel()) + " …");
            refreshState(true);
            return;
        }
        resolveRoom(input);
    }

    private void resolveRoom(final String input) {
        final String roomNo = RoomFinder.extractRoomNo(input);
        if (roomNo.isEmpty()) {
            setQueryStatus("没识别出宿舍号，请输入如 5号楼616 或 616");
            return;
        }
        final String hint = RoomFinder.extractBuildingHint(input);
        final ElectricityClient client = ElectricityClient.from(store);
        locating = true;
        btnQuery.setAlpha(0.5f);
        setQueryStatus("正在读取楼栋列表…（首次定位宿舍需要几秒）");
        Async.run(new Async.Task<List<RoomFinder.Building>>() {
            @Override
            public List<RoomFinder.Building> run() throws Exception {
                return RoomFinder.listBuildings(client);
            }
        }, new Async.Done<List<RoomFinder.Building>>() {
            @Override
            public void onResult(final List<RoomFinder.Building> buildings) {
                if (!uiReady()) {
                    return;
                }
                if (buildings == null || buildings.isEmpty()) {
                    failLocate("未读取到楼栋列表：完美校园学校参数可能不对，请点「重设完美校园参数」后重新识别链接");
                    return;
                }
                final List<RoomFinder.Building> matched = RoomFinder.matchBuildings(buildings, hint);
                if (matched.size() == 1) {
                    findInBuilding(client, matched.get(0), roomNo, input);
                    return;
                }
                if (matched.isEmpty() && hint.isEmpty() && buildings.size() == 1) {
                    findInBuilding(client, buildings.get(0), roomNo, input);
                    return;
                }
                final List<RoomFinder.Building> candidates =
                        matched.isEmpty() ? buildings : matched;
                String title = hint.isEmpty()
                        ? "选择宿舍楼（" + roomNo + " 室）"
                        : "没找到 " + hint + " 号楼，请选择宿舍楼（" + roomNo + " 室）";
                showBuildingPicker(title, candidates, new BuildingChosen() {
                    @Override
                    public void onChosen(RoomFinder.Building b) {
                        findInBuilding(client, b, roomNo, input);
                    }
                });
            }
        }, new Async.Fail() {
            @Override
            public void onError(Exception e) {
                if (!uiReady()) {
                    return;
                }
                failLocate("读取楼栋列表失败：" + msg(e));
            }
        });
    }

    private interface BuildingChosen {
        void onChosen(RoomFinder.Building b);
    }

    private void showBuildingPicker(String title, final List<RoomFinder.Building> buildings,
                                    final BuildingChosen cb) {
        if (!uiReady()) {
            return;
        }
        String[] labels = new String[buildings.size()];
        for (int i = 0; i < buildings.size(); i++) {
            labels[i] = buildings.get(i).label();
        }
        new AlertDialog.Builder(requireActivity())
                .setTitle(title)
                .setItems(labels, new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        cb.onChosen(buildings.get(which));
                    }
                })
                .setNegativeButton("取消", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        cancelLocate("已取消");
                    }
                })
                .setOnCancelListener(new DialogInterface.OnCancelListener() {
                    @Override
                    public void onCancel(DialogInterface dialog) {
                        cancelLocate("已取消");
                    }
                })
                .show();
    }

    private void findInBuilding(final ElectricityClient client, final RoomFinder.Building building,
                                final String roomNo, final String input) {
        setQueryStatus("正在 " + building.buildName + " 里查找房间 " + roomNo + " …");
        Async.run(new Async.Task<List<RoomFinder.FoundRoom>>() {
            @Override
            public List<RoomFinder.FoundRoom> run() throws Exception {
                return RoomFinder.findRooms(client, building, roomNo);
            }
        }, new Async.Done<List<RoomFinder.FoundRoom>>() {
            @Override
            public void onResult(final List<RoomFinder.FoundRoom> rooms) {
                if (!uiReady()) {
                    return;
                }
                if (rooms == null || rooms.isEmpty()) {
                    failLocate("在「" + building.label() + "」里没找到房间 " + roomNo + "，请检查宿舍号（如 5号楼616）");
                    return;
                }
                if (rooms.size() == 1) {
                    bindRoom(rooms.get(0), input);
                    return;
                }
                String[] labels = new String[rooms.size()];
                for (int i = 0; i < rooms.size(); i++) {
                    labels[i] = rooms.get(i).buildName + " " + rooms.get(i).roomName;
                }
                new AlertDialog.Builder(requireActivity())
                        .setTitle("找到多个同名房间，请选择")
                        .setItems(labels, new DialogInterface.OnClickListener() {
                            @Override
                            public void onClick(DialogInterface dialog, int which) {
                                bindRoom(rooms.get(which), input);
                            }
                        })
                        .setNegativeButton("取消", new DialogInterface.OnClickListener() {
                            @Override
                            public void onClick(DialogInterface dialog, int which) {
                                cancelLocate("已取消");
                            }
                        })
                        .setOnCancelListener(new DialogInterface.OnCancelListener() {
                            @Override
                            public void onCancel(DialogInterface dialog) {
                                cancelLocate("已取消");
                            }
                        })
                        .show();
            }
        }, new Async.Fail() {
            @Override
            public void onError(Exception e) {
                if (!uiReady()) {
                    return;
                }
                failLocate("查找房间失败：" + msg(e));
            }
        });
    }

    private void bindRoom(RoomFinder.FoundRoom fr, String input) {
        store.setElecRoom(fr.verify, fr.label);
        store.setElecRoomInput(input);
        if (!fr.verify.equals(store.getElecHistoryRoom())) {
            store.clearElecHistory();
            store.setElecHistoryRoom(fr.verify);
        }
        locating = false;
        btnQuery.setAlpha(1f);
        hideQueryStatus();
        tip("已定位宿舍：" + fr.label);
        renderState();
        refreshState(false);
    }

    private void failLocate(String text) {
        locating = false;
        btnQuery.setAlpha(1f);
        setQueryStatus(text);
        tip(text);
    }

    private void cancelLocate(String text) {
        locating = false;
        btnQuery.setAlpha(1f);
        setQueryStatus(text);
    }

    /** 输入归一化：忽略空格与全半角差异，用于判断是否同一宿舍号。 */
    private static String sameKey(String s) {
        if (s == null) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c >= '０' && c <= '９') {
                c = (char) (c - '０' + '0');
            }
            if (c == ' ' || c == '\u3000' || c == '\t') {
                continue;
            }
            sb.append(c);
        }
        return sb.toString().toLowerCase(Locale.ROOT);
    }

    private static boolean sameInput(String a, String b) {
        return sameKey(a).equals(sameKey(b));
    }

    // ------------------------------------------------------------------ //
    // 展示与估算
    // ------------------------------------------------------------------ //

    private void updateSetupVisibility() {
        cardSetup.setVisibility(store.hasElecSchool() ? View.GONE : View.VISIBLE);
        btnResetSchool.setVisibility(store.hasElecSchool() ? View.VISIBLE : View.GONE);
    }

    private void renderState() {
        if (!uiReady()) {
            return;
        }
        String qty = store.getElecQty();
        String unit = store.getElecUnit();
        boolean hasQty = qty != null && !qty.isEmpty();
        tvQuantity.setText(hasQty ? qty : "--");
        tvUnit.setText(unit == null || unit.isEmpty() ? "度" : unit);

        String roomLabel = store.getElecRoomLabel();
        if (roomLabel != null && !roomLabel.isEmpty()) {
            tvRoom.setText(roomLabel);
        } else {
            tvRoom.setText("尚未查询宿舍");
        }

        long at = store.elecTime();
        tvUpdated.setText(at <= 0 ? "尚未查询" : "更新于 "
                + new SimpleDateFormat("MM-dd HH:mm", Locale.CHINA).format(new Date(at)));

        // 电量提醒
        if (!hasQty) {
            tvElecHint.setText("");
        } else {
            StringBuilder hint = new StringBuilder();
            float value;
            try {
                value = Float.parseFloat(qty.trim());
            } catch (Exception e) {
                value = Float.NaN;
            }
            if (!Float.isNaN(value)) {
                if (value <= 0f) {
                    hint.append("电量已用尽或已欠费，请尽快在完美校园充值");
                } else if (value <= SessionStore.ELEC_LOW_THRESHOLD) {
                    hint.append("电量偏低（低于 ").append(formatThreshold()).append(" 度），建议尽快充值");
                }
            }
            // 注：网关返回的 description 多为「剩余电量」这类通用文案，不作为房间描述展示
            tvElecHint.setText(hint.toString());
        }

        // 还能用多久：按近 7 天平均用量估算
        List<ElectricityUsage.Sample> samples = ElectricityUsage.parse(store.loadElecHistory());
        ElectricityUsage.Estimate est = ElectricityUsage.estimate(samples, System.currentTimeMillis());
        if (store.hasElecRoom() && hasQty) {
            if (est.usable) {
                tvPredict.setText("还能用 " + daysText(est.daysLeft));
                StringBuilder d = new StringBuilder();
                d.append("近 ").append(spanText(est.spanDays)).append(" 天平均 ")
                        .append(fmt1(est.avgPerDay)).append(" 度/天 · 约至 ")
                        .append(new SimpleDateFormat("M月d日", Locale.CHINA).format(new Date(est.until)));
                if (est.daysLeft < 1) {
                    d.append("（约 ").append(Math.max(1, Math.round(est.daysLeft * 24))).append(" 小时）");
                }
                if (est.rechargeCount > 0) {
                    d.append(" · 已跳过 ").append(est.rechargeCount).append(" 次充值");
                }
                tvPredictDetail.setText(d.toString());
            } else {
                tvPredict.setText("用量采集中");
                String reason = est.reason == null || est.reason.isEmpty()
                        ? "采样点还不够，多查询几次后会自动估算" : est.reason;
                tvPredictDetail.setText(reason + " · 已记录 " + samples.size() + " 次查询");
            }
        } else {
            tvPredict.setText("--");
            tvPredictDetail.setText(store.hasElecRoom()
                    ? "点「刷新」或「查询」获取剩余电量后开始估算"
                    : "查询到剩余电量后，按近 7 天平均用量估算");
        }
    }

    private static String daysText(double days) {
        if (days >= 10) {
            return Math.round(days) + " 天";
        }
        if (days >= 1) {
            return String.format(Locale.CHINA, "%.1f 天", days);
        }
        return "不足 1 天";
    }

    private static final int WINDOW_DAYS_CLIP = ElectricityUsage.WINDOW_DAYS;

    private static String spanText(double spanDays) {
        if (spanDays >= WINDOW_DAYS_CLIP - 0.05) {
            return String.valueOf(WINDOW_DAYS_CLIP);
        }
        return fmt1(spanDays);
    }

    private static String fmt1(double v) {
        return String.format(Locale.CHINA, "%.1f", v);
    }

    private static String formatThreshold() {
        float t = SessionStore.ELEC_LOW_THRESHOLD;
        return t == Math.round(t) ? String.valueOf((int) t) : String.valueOf(t);
    }

    private void setQueryStatus(String text) {
        tvQueryStatus.setText(text == null ? "" : text);
        tvQueryStatus.setVisibility(View.VISIBLE);
    }

    private void hideQueryStatus() {
        tvQueryStatus.setVisibility(View.GONE);
    }

    // ------------------------------------------------------------------ //
    // 一次性识别完美校园参数
    // ------------------------------------------------------------------ //

    private void prefillFromClipboard() {
        if (store.hasElecSchool()) {
            return;
        }
        try {
            ClipboardManager cm = (ClipboardManager) requireContext()
                    .getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm == null || !cm.hasPrimaryClip()) {
                return;
            }
            ClipData clip = cm.getPrimaryClip();
            if (clip == null || clip.getItemCount() == 0) {
                return;
            }
            CharSequence cs = clip.getItemAt(0).coerceToText(requireContext());
            String text = cs == null ? "" : cs.toString().trim();
            if (text.contains("customerId=") || text.contains("17wanxiao")) {
                if (ElectricityClient.parsePayLink(text).isValid()) {
                    etPayLink.setText(text);
                    tvSetupStatus.setText("已检测到剪贴板中的完美校园链接，点「识别链接」即可");
                }
            }
        } catch (Exception ignored) {
            // 剪贴板不可用不影响手动配置
        }
    }

    private void parseLinkAndSave() {
        String link = etPayLink.getText() == null ? "" : etPayLink.getText().toString().trim();
        if (link.isEmpty()) {
            tip("请先粘贴完美校园「缴电费 / 用电支出」页面链接");
            return;
        }
        ElectricityClient.PayLinkInfo info = ElectricityClient.parsePayLink(link);
        if (!info.isValid()) {
            tvSetupStatus.setText("没从链接里认出学校代码或电费项目 ID。请确认复制的是完美校园「缴电费 / 用电支出」页面的完整链接"
                    + "（应包含 customerId=... 以及 billDetail 后的 item={...}），也可以点下方手动填写。");
            return;
        }
        store.setElecSchool(info.apiUrl, info.schoolcode, info.payproid, info.businesstype);
        clearRoomBinding();
        String name = info.payproname.isEmpty() ? "电费缴费项目" : info.payproname;
        tvSetupStatus.setText("");
        updateSetupVisibility();
        renderState();
        setQueryStatus("已识别「" + name + "」，现在输入宿舍号并点「查询」");
        tip("识别成功，输入宿舍号即可查询");
        etRoomNo.requestFocus();
    }

    private void saveManual() {
        String school = etSchoolCode.getText() == null ? "" : etSchoolCode.getText().toString().trim();
        String pay = etPayProId.getText() == null ? "" : etPayProId.getText().toString().trim();
        if (school.isEmpty() || pay.isEmpty()) {
            tvSetupStatus.setText("请填写学校代码（customerId）与电费缴费项目 ID（payproid）");
            return;
        }
        store.setElecSchool(SessionStore.DEFAULT_ELEC_API, school, pay, SessionStore.DEFAULT_ELEC_BIZ);
        clearRoomBinding();
        tvSetupStatus.setText("");
        updateSetupVisibility();
        renderState();
        setQueryStatus("学校参数已保存，现在输入宿舍号并点「查询」");
        tip("学校参数已保存");
        etRoomNo.requestFocus();
    }

    private void clearRoomBinding() {
        store.setElecRoom("", "");
        store.setElecRoomInput("");
        store.clearElecHistory();
    }

    private void confirmReset() {
        new AlertDialog.Builder(requireActivity())
                .setTitle("重设完美校园参数")
                .setMessage("将清除已保存的学校参数、宿舍绑定与用量采样记录（不影响教务登录与课表），确定吗？")
                .setNegativeButton("取消", null)
                .setPositiveButton("重设", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        store.setElecSchool("", "", "", SessionStore.DEFAULT_ELEC_BIZ);
                        clearRoomBinding();
                        etPayLink.setText("");
                        etSchoolCode.setText("");
                        etPayProId.setText("");
                        tvSetupStatus.setText("");
                        tvQueryStatus.setVisibility(View.GONE);
                        manualBox.setVisibility(View.GONE);
                        updateSetupVisibility();
                        renderState();
                    }
                }).show();
    }

    // ------------------------------------------------------------------ //
    // 查询剩余电量 + 记录采样
    // ------------------------------------------------------------------ //

    private void refreshState(final boolean userTriggered) {
        if (!store.hasElecRoom()) {
            if (userTriggered) {
                tip("请先输入宿舍号并点「查询」");
            }
            return;
        }
        if (refreshing || locating) {
            return;
        }
        refreshing = true;
        if (btnRefreshState != null) {
            btnRefreshState.setAlpha(0.5f);
        }
        if (userTriggered) {
            setQueryStatus("正在查询剩余电量…");
        }
        Async.run(new Async.Task<ElectricityClient.State>() {
            @Override
            public ElectricityClient.State run() throws Exception {
                return ElectricityClient.from(store).withRoom(store.getElecRoomVerify()).roomState();
            }
        }, new Async.Done<ElectricityClient.State>() {
            @Override
            public void onResult(ElectricityClient.State state) {
                refreshing = false;
                if (!uiReady()) {
                    return;
                }
                btnRefreshState.setAlpha(1f);
                store.saveElecReading(state.quantity, state.unit, state.description);
                recordSample(state.quantity);
                if (userTriggered) {
                    hideQueryStatus();
                }
                renderState();
                if (userTriggered) {
                    tip("已更新");
                }
            }
        }, new Async.Fail() {
            @Override
            public void onError(Exception e) {
                refreshing = false;
                if (!uiReady()) {
                    return;
                }
                btnRefreshState.setAlpha(1f);
                String text = "查询失败：" + msg(e);
                renderState();
                if (userTriggered) {
                    setQueryStatus(text);
                } else {
                    tvElecHint.setText(text);
                }
                if (userTriggered) {
                    tip(text);
                }
            }
        });
    }

    /** 把本次读数写入采样历史（同房间累计，换宿舍自动清空）。 */
    private void recordSample(String quantity) {
        if (quantity == null) {
            return;
        }
        double q;
        try {
            q = Double.parseDouble(quantity.trim());
        } catch (Exception e) {
            return;
        }
        String verify = store.getElecRoomVerify();
        List<ElectricityUsage.Sample> samples = ElectricityUsage.parse(store.loadElecHistory());
        if (!verify.equals(store.getElecHistoryRoom())) {
            samples.clear();
            store.setElecHistoryRoom(verify);
        }
        ElectricityUsage.addSample(samples, System.currentTimeMillis(), q);
        store.saveElecHistory(ElectricityUsage.toJson(samples));
    }

    private static String msg(Exception e) {
        return e == null || e.getMessage() == null ? "未知错误" : e.getMessage();
    }

    private void tip(String text) {
        if (!isAdded()) {
            return;
        }
        if (toast != null) {
            toast.cancel();
        }
        toast = Toast.makeText(requireContext(), text, Toast.LENGTH_SHORT);
        toast.show();
    }
}
