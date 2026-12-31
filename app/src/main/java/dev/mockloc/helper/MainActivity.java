package dev.mockloc.helper;

import android.Manifest;
import android.app.Activity;
import android.app.ActivityManager;
import android.app.AlertDialog;
import android.app.AppOpsManager;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.Paint;
import android.location.Location;
import android.location.LocationManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Process;
import android.text.InputType;
import android.text.TextUtils;
import android.util.Log;
import android.view.Gravity;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * Minimal UI for the mock location helper. The same service can be controlled
 * entirely through adb without opening this Activity.
 */
public class MainActivity extends Activity {
    private static final String TAG = "MockLocHelper";
    private static final int REQ_PERMISSIONS = 1001;
    private static final String STORE_FILE = "locations.json";

    private static final int BLUE = Color.rgb(33, 150, 243);
    private static final int LINK_BLUE = Color.rgb(25, 118, 210);
    private static final int GRAY = Color.rgb(203, 207, 214);
    private static final int WHITE = Color.WHITE;
    private static final int MUTED = Color.rgb(120, 126, 136);
    private static final int CODE_BG = Color.rgb(242, 244, 247);

    private EditText latInput;
    private EditText lngInput;
    private EditText nameInput;
    private TextView statusView;
    private TextView probeView;
    private Button startBtn;
    private Button stopBtn;
    private Button probeBtn;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        ScrollView scroll = new ScrollView(this);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setGravity(Gravity.TOP | Gravity.START);
        int pad = dp(20);
        root.setPadding(pad, pad, pad, pad);

        TextView title = new TextView(this);
        title.setText("MockLoc Helper");
        title.setTextSize(22);
        title.setTextColor(Color.rgb(24, 32, 48));
        root.addView(title);

        statusView = new TextView(this);
        statusView.setTextSize(14);
        statusView.setPadding(0, dp(10), 0, dp(10));
        root.addView(statusView);

        TextView helpView = new TextView(this);
        helpView.setTextSize(13);
        helpView.setTextColor(MUTED);
        helpView.setPadding(0, 0, 0, dp(2));
        helpView.setText("地址的GPS坐标可问大模型");
        root.addView(helpView);

        // Display order: longitude first, latitude second (common convention in China).
        lngInput = labeledInput(root, "经度 longitude", "116.4074");
        latInput = labeledInput(root, "纬度 latitude", "39.9042");

        // Name input + "保存 / 加载" link buttons on the same row.
        LinearLayout nameRow = new LinearLayout(this);
        nameRow.setOrientation(LinearLayout.HORIZONTAL);
        nameRow.setGravity(Gravity.CENTER_VERTICAL);
        nameRow.setPadding(0, dp(8), 0, 0);

        nameInput = new EditText(this);
        nameInput.setHint("坐标名称（用于保存）");
        nameInput.setText("北京");
        nameInput.setInputType(InputType.TYPE_CLASS_TEXT);
        nameInput.setLayoutParams(new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        nameRow.addView(nameInput);

        nameRow.addView(linkButton("保存", v -> saveCurrentLocation()));
        nameRow.addView(linkButton("加载", v -> showLoadDialog()));
        root.addView(nameRow);

        startBtn = new Button(this);
        startBtn.setOnClickListener(v -> ensurePermissionsAndStart());
        root.addView(startBtn);

        stopBtn = new Button(this);
        stopBtn.setOnClickListener(v -> {
            stopService(new Intent(this, MockLocationService.class));
            MockLocationService.isRunning = false;
            refreshButtons();
            refreshStatus();
            probeLocation();
        });
        root.addView(stopBtn);

        probeBtn = new Button(this);
        probeBtn.setOnClickListener(v -> probeLocation());
        root.addView(probeBtn);

        probeView = new TextView(this);
        probeView.setTextSize(13);
        probeView.setPadding(0, dp(8), 0, 0);
        root.addView(probeView);

        addSectionTitle(root, "方式一 · 纯手机操作（推荐，无需电脑 / adb）");
        addInfoCard(root, "1. 开发者选项 → 选择模拟位置信息应用 → MockLoc Helper\n"
                + "2. 在上方输入经纬度，点「开始模拟」即可\n"
                + "注意：关闭开发者选项总开关会撤销授权，使用时需保持开启");

        addSectionTitle(root, "方式二 · 电脑 adb 控制（二选一即可，不用两种方式都做）");
        addInfoCard(root, "在电脑命令行终端执行，手机需开启「USB 调试」并连接电脑；点击下面条目复制命令。");
        addCopyableCommand(root, "① 授权模拟位置",
                "adb shell appops set dev.mockloc.helper android:mock_location allow");
        addCopyableCommand(root, "② 授予定位权限",
                "adb shell pm grant dev.mockloc.helper android.permission.ACCESS_FINE_LOCATION");
        addCopyableCommand(root, "③ 启动 / 更新坐标",
                "adb shell am start-foreground-service -n dev.mockloc.helper/.MockLocationService --es lng 116.4074 --es lat 39.9042");
        addCopyableCommand(root, "④ 停止模拟",
                "adb shell am stopservice -n dev.mockloc.helper/.MockLocationService");
        addCopyableCommand(root, "⑤ 撤销授权",
                "adb shell appops set dev.mockloc.helper android:mock_location deny");

        scroll.addView(root);
        setContentView(scroll);
        refreshStatus();
        refreshButtons();
    }

    @Override
    protected void onResume() {
        super.onResume();
        // Static flag can be lost if the process was recreated while the service lived on.
        if (!MockLocationService.isRunning && isServiceAlive()) {
            MockLocationService.isRunning = true;
        }
        refreshStatus();
        refreshButtons();
        probeLocation();
    }

    private boolean isServiceAlive() {
        ActivityManager am = (ActivityManager) getSystemService(Context.ACTIVITY_SERVICE);
        if (am == null) return false;
        for (ActivityManager.RunningServiceInfo info : am.getRunningServices(Integer.MAX_VALUE)) {
            if (MockLocationService.class.getName().equals(info.service.getClassName())) {
                return true;
            }
        }
        return false;
    }

    // ---------- button state: exactly one enabled (blue), the other disabled (gray) ----------

    private void refreshButtons() {
        boolean running = MockLocationService.isRunning;
        styleButton(startBtn, !running, "开始模拟");
        styleButton(stopBtn, running, "停止模拟");
        styleButton(probeBtn, true, "读取当前系统位置");
    }

    private static void styleButton(Button button, boolean active, String text) {
        button.setText(text);
        button.setEnabled(active);
        button.setBackgroundColor(active ? BLUE : GRAY);
        button.setTextColor(active ? WHITE : MUTED);
    }

    private TextView linkButton(String text, android.view.View.OnClickListener listener) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextSize(15);
        tv.setTextColor(LINK_BLUE);
        tv.setPaintFlags(tv.getPaintFlags() | Paint.UNDERLINE_TEXT_FLAG);
        tv.setPadding(dp(10), dp(8), dp(4), dp(8));
        tv.setClickable(true);
        tv.setOnClickListener(listener);
        return tv;
    }

    private void addSectionTitle(LinearLayout parent, String text) {
        TextView title = new TextView(this);
        title.setText(text);
        title.setTextSize(14);
        title.setTextColor(Color.rgb(33, 150, 243));
        title.setPadding(0, dp(16), 0, dp(6));
        parent.addView(title);
    }

    private void addInfoCard(LinearLayout parent, String text) {
        TextView card = new TextView(this);
        card.setText(text);
        card.setTextSize(12);
        card.setTextColor(Color.rgb(70, 80, 96));
        card.setBackgroundColor(CODE_BG);
        card.setPadding(dp(10), dp(10), dp(10), dp(10));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(6);
        card.setLayoutParams(lp);
        parent.addView(card);
    }

    private void addCopyableCommand(LinearLayout parent, String label, String command) {
        TextView item = new TextView(this);
        item.setText(command);
        item.setTextSize(12);
        item.setTextColor(LINK_BLUE);
        item.setBackgroundColor(CODE_BG);
        item.setPadding(dp(10), dp(10), dp(10), dp(10));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(6);
        item.setLayoutParams(lp);
        item.setClickable(true);
        item.setOnClickListener(v -> copyToClipboard(command, label));
        parent.addView(item);
    }

    private void copyToClipboard(String text, String label) {
        ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
        if (cm != null) {
            cm.setPrimaryClip(ClipData.newPlainText(label, text));
        }
        toast("已复制：" + label);
    }

    // ---------- named coordinate storage ----------

    private File storeFile() {
        return new File(getFilesDir(), STORE_FILE);
    }

    private JSONArray readStore() {
        File file = storeFile();
        if (!file.exists()) return new JSONArray();
        try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(new FileInputStream(file), StandardCharsets.UTF_8))) {
            StringBuilder sb = new StringBuilder();
            String line;
            while ((line = reader.readLine()) != null) sb.append(line);
            return new JSONArray(sb.toString());
        } catch (Exception e) {
            Log.e(TAG, "Failed to read " + STORE_FILE, e);
            return new JSONArray();
        }
    }

    private void writeStore(JSONArray arr) throws Exception {
        try (OutputStreamWriter writer = new OutputStreamWriter(
                new FileOutputStream(storeFile(), false), StandardCharsets.UTF_8)) {
            writer.write(arr.toString(2));
        }
    }

    /** Returns {lat, lng} parsed from the input boxes (displayed lng first, lat second). */
    private double[] parseInputs() {
        try {
            double lng = Double.parseDouble(lngInput.getText().toString().trim());
            double lat = Double.parseDouble(latInput.getText().toString().trim());
            if (lat < -90 || lat > 90 || lng < -180 || lng > 180) {
                toast("经纬度超出范围");
                return null;
            }
            return new double[]{lat, lng};
        } catch (NumberFormatException e) {
            toast("经纬度格式不正确");
            return null;
        }
    }

    private void saveCurrentLocation() {
        String name = nameInput.getText().toString().trim();
        if (TextUtils.isEmpty(name)) {
            toast("请先输入坐标名称");
            return;
        }
        // Always save what the user entered; never overwrite their edits with the old
        // coordinates currently being injected.
        double[] values = parseInputs();
        if (values == null) return;

        JSONObject item = new JSONObject();
        try {
            item.put("name", name);
            item.put("lat", values[0]);
            item.put("lng", values[1]);
            item.put("accuracy", MockLocationService.currentAccuracy);
        } catch (Exception e) {
            toast("保存失败");
            return;
        }

        try {
            JSONArray arr = readStore();
            boolean replaced = false;
            for (int i = 0; i < arr.length(); i++) {
                JSONObject existing = arr.optJSONObject(i);
                if (existing != null && name.equals(existing.optString("name"))) {
                    arr.put(i, item);
                    replaced = true;
                    break;
                }
            }
            if (!replaced) arr.put(item);
            writeStore(arr);

            // If the service is already running, apply the edited coordinates at once.
            boolean running = MockLocationService.isRunning || isServiceAlive();
            if (running) {
                dispatchToService(values[1], values[0]);
                toast((replaced ? "已更新并应用：" : "已保存并应用：") + name);
            } else {
                toast(replaced ? "已更新坐标：" + name : "已保存坐标：" + name);
            }
        } catch (Exception e) {
            Log.e(TAG, "Failed to write " + STORE_FILE, e);
            toast("保存失败：" + e.getMessage());
        }
    }

    private void dispatchToService(double lng, double lat) {
        Intent intent = new Intent(this, MockLocationService.class);
        intent.putExtra("lat", lat);
        intent.putExtra("lng", lng);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            startForegroundService(intent);
        } else {
            startService(intent);
        }
        MockLocationService.currentLat = lat;
        MockLocationService.currentLng = lng;
    }

    private void showLoadDialog() {
        JSONArray arr = readStore();
        if (arr.length() == 0) {
            toast("还没有保存的坐标");
            return;
        }
        String[] names = new String[arr.length()];
        for (int i = 0; i < arr.length(); i++) {
            JSONObject item = arr.optJSONObject(i);
            names[i] = item == null ? "(无效)" : item.optString("name", "(未命名)");
        }
        new AlertDialog.Builder(this)
                .setTitle("选择已保存的坐标")
                .setItems(names, (dialog, which) -> {
                    JSONObject item = arr.optJSONObject(which);
                    if (item == null) return;
                    latInput.setText(String.valueOf(item.optDouble("lat")));
                    lngInput.setText(String.valueOf(item.optDouble("lng")));
                    nameInput.setText(item.optString("name", ""));
                    ensurePermissionsAndStart();
                })
                .setNegativeButton("取消", null)
                .show();
    }

    // ---------- location probe ----------

    private void probeLocation() {
        if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION)
                != PackageManager.PERMISSION_GRANTED) {
            probeView.setText("无定位权限，无法探测");
            return;
        }
        LocationManager lm = (LocationManager) getSystemService(Context.LOCATION_SERVICE);
        Location gps = lm == null ? null : lm.getLastKnownLocation(LocationManager.GPS_PROVIDER);
        Location net = lm == null ? null : lm.getLastKnownLocation(LocationManager.NETWORK_PROVIDER);
        probeView.setText("GPS: " + format(gps) + "\nNET: " + format(net));
    }

    private static String format(Location loc) {
        if (loc == null) return "无";
        // Display order: longitude, latitude.
        return String.format("%.6f, %.6f  mock=%s",
                loc.getLongitude(), loc.getLatitude(), loc.isFromMockProvider());
    }

    private EditText labeledInput(LinearLayout parent, String label, String defValue) {
        TextView tv = new TextView(this);
        tv.setText(label);
        tv.setTextSize(14);
        tv.setPadding(0, dp(8), 0, dp(2));
        parent.addView(tv);

        EditText et = new EditText(this);
        et.setText(defValue);
        et.setInputType(InputType.TYPE_CLASS_NUMBER
                | InputType.TYPE_NUMBER_FLAG_DECIMAL
                | InputType.TYPE_NUMBER_FLAG_SIGNED);
        parent.addView(et);
        return et;
    }

    private void refreshStatus() {
        AppOpsManager aom = (AppOpsManager) getSystemService(Context.APP_OPS_SERVICE);
        boolean allowed = aom != null && aom.checkOpNoThrow(
                AppOpsManager.OPSTR_MOCK_LOCATION,
                Process.myUid(),
                getPackageName()) == AppOpsManager.MODE_ALLOWED;
        statusView.setText(allowed
                ? "模拟位置授权：已允许 ✓"
                : "模拟位置授权：未允许 ✗（请按下方说明授权，否则注入会失败）");
        statusView.setTextColor(allowed ? Color.rgb(21, 128, 61) : Color.rgb(200, 40, 40));
    }

    private void ensurePermissionsAndStart() {
        List<String> needed = new ArrayList<>();
        if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION)
                != PackageManager.PERMISSION_GRANTED) {
            needed.add(Manifest.permission.ACCESS_FINE_LOCATION);
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED) {
            needed.add(Manifest.permission.POST_NOTIFICATIONS);
        }
        if (!needed.isEmpty()) {
            requestPermissions(needed.toArray(new String[0]), REQ_PERMISSIONS);
            return;
        }
        startMock();
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == REQ_PERMISSIONS) {
            startMock();
        }
    }

    private void startMock() {
        double[] values = parseInputs();
        if (values == null) return;

        dispatchToService(values[1], values[0]);
        MockLocationService.isRunning = true;
        refreshButtons();
        toast("已请求启动模拟位置（经度,纬度）：" + values[1] + "," + values[0]);
    }

    private void toast(String message) {
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show();
    }

    private int dp(int value) {
        return (int) (value * getResources().getDisplayMetrics().density + 0.5f);
    }
}
