package edu.nustti.timetable.ui;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.DialogInterface;
import android.os.Bundle;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.List;
import java.util.Locale;

import edu.nustti.timetable.R;
import edu.nustti.timetable.api.Async;
import edu.nustti.timetable.data.SessionStore;
import edu.nustti.timetable.edu.ElectricityClient;

/**
 * 宿舍电费页：通过完美校园云支付网关免登录查询宿舍剩余电量。
 *
 * <p>首次使用：粘贴完美校园缴费页链接自动识别（或手动填写学校代码 + 电费缴费项目 ID），
 * 再按 校区 → 楼栋 → 楼层 → 房间 逐级选择宿舍并绑定 roomverify；之后打开本页即可查看/刷新剩余电量。</p>
 */
public class ElectricityActivity extends AppCompatActivity {

    private SessionStore store;

    private LinearLayout cardSetup;
    private TextView tvQuantity, tvUnit, tvRoom, tvUpdated, tvElecHint, tvSetupStatus, btnRefresh;
    private EditText etPayLink, etSchoolCode, etPayProId;

    private boolean refreshing;
    private boolean picking;
    private Toast toast;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_electricity);
        store = new SessionStore(this);

        cardSetup = findViewById(R.id.cardSetup);
        tvQuantity = findViewById(R.id.tvQuantity);
        tvUnit = findViewById(R.id.tvUnit);
        tvRoom = findViewById(R.id.tvRoom);
        tvUpdated = findViewById(R.id.tvUpdated);
        tvElecHint = findViewById(R.id.tvElecHint);
        tvSetupStatus = findViewById(R.id.tvSetupStatus);
        btnRefresh = findViewById(R.id.btnRefresh);
        etPayLink = findViewById(R.id.etPayLink);
        etSchoolCode = findViewById(R.id.etSchoolCode);
        etPayProId = findViewById(R.id.etPayProId);

        findViewById(R.id.btnBack).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                finish();
            }
        });
        btnRefresh.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                refreshState(true);
            }
        });
        findViewById(R.id.btnParseLink).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                parseLinkAndPick();
            }
        });
        findViewById(R.id.btnManualPick).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                manualPick();
            }
        });
        findViewById(R.id.btnChangeRoom).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (!store.hasElecSchool()) {
                    tip("请先完成下方学校参数配置");
                    cardSetup.setVisibility(View.VISIBLE);
                    return;
                }
                startRoomPicker();
            }
        });
        findViewById(R.id.btnResetSchool).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                confirmReset();
            }
        });

        etSchoolCode.setText(store.getElecSchoolCode());
        etPayProId.setText(store.getElecPayProId());
        renderState();
        updateVisibility();
        prefillFromClipboard();

        if (store.hasElecRoom()) {
            refreshState(false);
        }
    }

    // ------------------------------------------------------------------ //
    // 展示
    // ------------------------------------------------------------------ //

    private void updateVisibility() {
        cardSetup.setVisibility(store.hasElecRoom() ? View.GONE : View.VISIBLE);
    }

    /** 按本地保存的配置与最近一次读数渲染余额卡片。 */
    private void renderState() {
        String qty = store.getElecQty();
        String unit = store.getElecUnit();
        tvQuantity.setText(qty == null || qty.isEmpty() ? "--" : qty);
        tvUnit.setText(unit == null || unit.isEmpty() ? "度" : unit);

        String roomLabel = store.getElecRoomLabel();
        String roomVerify = store.getElecRoomVerify();
        if (roomLabel != null && !roomLabel.isEmpty()) {
            tvRoom.setText(roomLabel);
        } else if (roomVerify != null && !roomVerify.isEmpty()) {
            tvRoom.setText("已绑定宿舍（" + roomVerify + "）");
        } else {
            tvRoom.setText("尚未选择宿舍");
        }

        long at = store.elecTime();
        tvUpdated.setText(at <= 0 ? "尚未查询" : "更新于 "
                + new SimpleDateFormat("MM-dd HH:mm", Locale.CHINA).format(new Date(at)));

        if (qty == null || qty.isEmpty()) {
            tvElecHint.setText(store.hasElecRoom() ? "点击右上角「刷新」查询当前剩余电量" : "");
            return;
        }
        float value;
        try {
            value = Float.parseFloat(qty.trim());
        } catch (Exception e) {
            value = Float.NaN;
        }
        StringBuilder hint = new StringBuilder();
        if (!Float.isNaN(value)) {
            if (value <= 0f) {
                hint.append("电量已用尽或已欠费，请尽快在完美校园充值");
            } else if (value <= SessionStore.ELEC_LOW_THRESHOLD) {
                hint.append("电量偏低（低于 ").append(formatThreshold()).append(" 度），建议尽快充值");
            }
        }
        String desc = store.getElecDesc();
        if (desc != null && !desc.isEmpty()) {
            if (hint.length() > 0) {
                hint.append("\n");
            }
            hint.append("电表/房间描述：").append(desc);
        }
        tvElecHint.setText(hint.toString());
    }

    private static String formatThreshold() {
        float t = SessionStore.ELEC_LOW_THRESHOLD;
        return t == Math.round(t) ? String.valueOf((int) t) : String.valueOf(t);
    }

    /** 首次打开且未配置时，如果剪贴板里正好是完美校园链接，自动填入输入框。 */
    private void prefillFromClipboard() {
        if (store.hasElecSchool()) {
            return;
        }
        try {
            ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm == null || !cm.hasPrimaryClip()) {
                return;
            }
            ClipData clip = cm.getPrimaryClip();
            if (clip == null || clip.getItemCount() == 0) {
                return;
            }
            CharSequence cs = clip.getItemAt(0).coerceToText(this);
            String text = cs == null ? "" : cs.toString().trim();
            if (text.contains("customerId=") || text.contains("17wanxiao")) {
                if (ElectricityClient.parsePayLink(text).isValid()) {
                    etPayLink.setText(text);
                    tvSetupStatus.setText("已检测到剪贴板中的完美校园缴费链接，点击「识别链接并选择宿舍」即可。");
                }
            }
        } catch (Exception ignored) {
            // 读取剪贴板失败不影响手动配置
        }
    }

    // ------------------------------------------------------------------ //
    // 配置：链接识别 / 手动填写
    // ------------------------------------------------------------------ //

    private void parseLinkAndPick() {
        String link = etPayLink.getText() == null ? "" : etPayLink.getText().toString().trim();
        if (link.isEmpty()) {
            tip("请先粘贴完美校园「缴电费 / 用电支出」页面链接");
            return;
        }
        ElectricityClient.PayLinkInfo info = ElectricityClient.parsePayLink(link);
        if (!info.isValid()) {
            tvSetupStatus.setText("未能从链接中识别出学校代码或电费缴费项目 ID。\n请确认复制的是完美校园「缴电费 / 用电支出」页面的完整链接"
                    + "（应包含 customerId=... 以及 billDetail 后 item={...} 参数），也可以展开下方手动填写。");
            return;
        }
        etSchoolCode.setText(info.schoolcode);
        etPayProId.setText(info.payproid);
        store.setElecSchool(info.apiUrl, info.schoolcode, info.payproid, info.businesstype);
        String name = info.payproname.isEmpty() ? "电费缴费项目" : info.payproname;
        tvSetupStatus.setText("已识别「" + name + "」：学校代码 " + info.schoolcode
                + "，项目 ID " + info.payproid + "，业务类型 " + info.businesstype + "\n正在读取校区列表…");
        startRoomPicker();
    }

    private void manualPick() {
        String school = etSchoolCode.getText() == null ? "" : etSchoolCode.getText().toString().trim();
        String pay = etPayProId.getText() == null ? "" : etPayProId.getText().toString().trim();
        if (school.isEmpty() || pay.isEmpty()) {
            tip("请填写学校代码与电费缴费项目 ID，或直接粘贴缴费链接识别");
            return;
        }
        store.setElecSchool(store.getElecApiUrl(), school, pay, store.getElecBizType());
        tvSetupStatus.setText("正在验证学校参数并读取校区列表…");
        startRoomPicker();
    }

    private void confirmReset() {
        new AlertDialog.Builder(this)
                .setTitle("重设学校参数")
                .setMessage("将清除已保存的学校代码、缴费项目与宿舍绑定（不影响教务登录与课表），确定吗？")
                .setNegativeButton("取消", null)
                .setPositiveButton("重设", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        store.setElecSchool("", "", "", SessionStore.DEFAULT_ELEC_BIZ);
                        store.setElecRoom("", "");
                        etPayLink.setText("");
                        etSchoolCode.setText("");
                        etPayProId.setText("");
                        tvSetupStatus.setText("");
                        cardSetup.setVisibility(View.VISIBLE);
                        renderState();
                    }
                }).show();
    }

    // ------------------------------------------------------------------ //
    // 房间树逐级选择：校区 → 楼栋 → 楼层 → 房间
    // ------------------------------------------------------------------ //

    private interface OnRoomChosen {
        void onChosen(String id, String name);
    }

    private void startRoomPicker() {
        if (picking) {
            return;
        }
        picking = true;
        final ElectricityClient client = ElectricityClient.from(store);
        if (!store.hasElecRoom()) {
            tvSetupStatus.setText("正在读取校区列表…");
        } else {
            tvElecHint.setText("正在读取校区列表…");
        }
        Async.run(new Async.Task<List<ElectricityClient.Room>>() {
            @Override
            public List<ElectricityClient.Room> run() throws Exception {
                return client.rooms(1, "0", "0", "0");
            }
        }, new Async.Done<List<ElectricityClient.Room>>() {
            @Override
            public void onResult(final List<ElectricityClient.Room> areas) {
                if (areas == null || areas.isEmpty()) {
                    picking = false;
                    setupFail("未读取到校区列表：请检查学校代码 / 缴费项目 ID 是否正确。");
                    return;
                }
                choose("选择校区", areas, new OnRoomChosen() {
                    @Override
                    public void onChosen(String areaId, String areaName) {
                        pickBuildings(client, areaId, areaName);
                    }
                }, new Runnable() {
                    @Override
                    public void run() {
                        picking = false;
                        setupStatus("已取消选择校区。");
                    }
                });
            }
        }, new Async.Fail() {
            @Override
            public void onError(Exception e) {
                picking = false;
                setupFail("读取校区失败：" + msg(e));
            }
        });
    }

    private void pickBuildings(final ElectricityClient client, final String areaId, final String areaName) {
        setupStatus("正在读取「" + areaName + "」的楼栋列表…");
        Async.run(new Async.Task<List<ElectricityClient.Room>>() {
            @Override
            public List<ElectricityClient.Room> run() throws Exception {
                return client.rooms(2, areaId, "0", "0");
            }
        }, new Async.Done<List<ElectricityClient.Room>>() {
            @Override
            public void onResult(final List<ElectricityClient.Room> buildings) {
                if (buildings == null || buildings.isEmpty()) {
                    picking = false;
                    setupFail("未读取到楼栋列表，请更换校区重试。");
                    return;
                }
                choose("选择楼栋（" + areaName + "）", buildings, new OnRoomChosen() {
                    @Override
                    public void onChosen(String buildId, String buildName) {
                        pickFloors(client, areaId, areaName, buildId, buildName);
                    }
                }, new Runnable() {
                    @Override
                    public void run() {
                        picking = false;
                        setupStatus("已取消选择楼栋。");
                    }
                });
            }
        }, new Async.Fail() {
            @Override
            public void onError(Exception e) {
                picking = false;
                setupFail("读取楼栋失败：" + msg(e));
            }
        });
    }

    private void pickFloors(final ElectricityClient client, final String areaId, final String areaName,
                            final String buildId, final String buildName) {
        setupStatus("正在读取「" + buildName + "」的楼层列表…");
        Async.run(new Async.Task<List<ElectricityClient.Room>>() {
            @Override
            public List<ElectricityClient.Room> run() throws Exception {
                return client.rooms(3, areaId, buildId, "0");
            }
        }, new Async.Done<List<ElectricityClient.Room>>() {
            @Override
            public void onResult(final List<ElectricityClient.Room> floors) {
                if (floors == null || floors.isEmpty()) {
                    picking = false;
                    setupFail("未读取到楼层列表，请更换楼栋重试。");
                    return;
                }
                choose("选择楼层（" + buildName + "）", floors, new OnRoomChosen() {
                    @Override
                    public void onChosen(String levelId, String levelName) {
                        pickRooms(client, areaId, areaName, buildId, buildName, levelId, levelName);
                    }
                }, new Runnable() {
                    @Override
                    public void run() {
                        picking = false;
                        setupStatus("已取消选择楼层。");
                    }
                });
            }
        }, new Async.Fail() {
            @Override
            public void onError(Exception e) {
                picking = false;
                setupFail("读取楼层失败：" + msg(e));
            }
        });
    }

    private void pickRooms(final ElectricityClient client, final String areaId, final String areaName,
                           final String buildId, final String buildName,
                           final String levelId, final String levelName) {
        setupStatus("正在读取房间列表…");
        Async.run(new Async.Task<List<ElectricityClient.Room>>() {
            @Override
            public List<ElectricityClient.Room> run() throws Exception {
                return client.rooms(4, areaId, buildId, levelId);
            }
        }, new Async.Done<List<ElectricityClient.Room>>() {
            @Override
            public void onResult(final List<ElectricityClient.Room> rooms) {
                if (rooms == null || rooms.isEmpty()) {
                    picking = false;
                    setupFail("未读取到房间列表，请更换楼层重试。");
                    return;
                }
                choose("选择房间（" + buildName + "）", rooms, new OnRoomChosen() {
                    @Override
                    public void onChosen(String roomVerify, String roomName) {
                        picking = false;
                        String label = buildName + " " + roomName;
                        if (areaName != null && !areaName.isEmpty() && !label.contains(areaName)) {
                            label = areaName + " " + label;
                        }
                        store.setElecRoom(roomVerify, label);
                        tvSetupStatus.setText("");
                        updateVisibility();
                        renderState();
                        tvElecHint.setText("已绑定「" + label + "」，正在查询电量…");
                        tip("宿舍已绑定");
                        refreshState(false);
                    }
                }, new Runnable() {
                    @Override
                    public void run() {
                        picking = false;
                        setupStatus("已取消选择房间。");
                    }
                });
            }
        }, new Async.Fail() {
            @Override
            public void onError(Exception e) {
                picking = false;
                setupFail("读取房间失败：" + msg(e));
            }
        });
    }

    private void choose(String title, List<ElectricityClient.Room> rooms,
                        final OnRoomChosen onChosen, final Runnable onCancel) {
        if (isFinishing() || isDestroyed()) {
            if (onCancel != null) {
                onCancel.run();
            }
            return;
        }
        String[] labels = new String[rooms.size()];
        for (int i = 0; i < rooms.size(); i++) {
            ElectricityClient.Room r = rooms.get(i);
            labels[i] = r.name == null || r.name.isEmpty() ? r.id : r.name;
        }
        new AlertDialog.Builder(this)
                .setTitle(title)
                .setItems(labels, new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        ElectricityClient.Room r = rooms.get(which);
                        String name = r.name == null || r.name.isEmpty() ? r.id : r.name;
                        onChosen.onChosen(r.id, name);
                    }
                })
                .setNegativeButton("取消", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        if (onCancel != null) {
                            onCancel.run();
                        }
                    }
                })
                .setOnCancelListener(new DialogInterface.OnCancelListener() {
                    @Override
                    public void onCancel(DialogInterface dialog) {
                        if (onCancel != null) {
                            onCancel.run();
                        }
                    }
                })
                .show();
    }

    private void setupStatus(String text) {
        if (cardSetup.getVisibility() == View.VISIBLE) {
            tvSetupStatus.setText(text);
        } else {
            tvElecHint.setText(text);
        }
    }

    private void setupFail(String text) {
        if (cardSetup.getVisibility() == View.VISIBLE) {
            tvSetupStatus.setText(text);
        } else {
            tvElecHint.setText(text);
        }
        tip(text);
    }

    // ------------------------------------------------------------------ //
    // 电量查询
    // ------------------------------------------------------------------ //

    private void refreshState(final boolean userTriggered) {
        if (!store.hasElecRoom()) {
            if (userTriggered) {
                tip("请先完成配置并选择宿舍");
                cardSetup.setVisibility(View.VISIBLE);
            }
            return;
        }
        if (refreshing || picking) {
            return;
        }
        refreshing = true;
        btnRefresh.setAlpha(0.5f);
        if (userTriggered) {
            tvElecHint.setText("正在查询剩余电量…");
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
                if (isFinishing() || isDestroyed()) {
                    return;
                }
                btnRefresh.setAlpha(1f);
                store.saveElecReading(state.quantity, state.unit, state.description);
                renderState();
                if (userTriggered) {
                    tip("已更新");
                }
            }
        }, new Async.Fail() {
            @Override
            public void onError(Exception e) {
                refreshing = false;
                if (isFinishing() || isDestroyed()) {
                    return;
                }
                btnRefresh.setAlpha(1f);
                String text = "刷新失败：" + msg(e);
                renderState();
                tvElecHint.setText(text);
                if (userTriggered) {
                    tip(text);
                }
            }
        });
    }

    private static String msg(Exception e) {
        return e == null || e.getMessage() == null ? "未知错误" : e.getMessage();
    }

    private void tip(String text) {
        if (toast != null) {
            toast.cancel();
        }
        toast = Toast.makeText(this, text, Toast.LENGTH_SHORT);
        toast.show();
    }
}
