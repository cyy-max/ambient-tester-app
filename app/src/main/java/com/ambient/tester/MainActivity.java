package com.ambient.tester;

import android.Manifest;
import android.app.Activity;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothGatt;
import android.bluetooth.BluetoothGattCallback;
import android.bluetooth.BluetoothGattCharacteristic;
import android.bluetooth.BluetoothGattService;
import android.bluetooth.BluetoothManager;
import android.bluetooth.BluetoothProfile;
import android.bluetooth.le.BluetoothLeScanner;
import android.bluetooth.le.ScanCallback;
import android.bluetooth.le.ScanResult;
import android.bluetooth.le.ScanSettings;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.ParcelUuid;
import android.util.TypedValue;
import android.view.Gravity;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

import java.util.List;
import java.util.Locale;
import java.util.UUID;

public class MainActivity extends Activity {
    private static final UUID SERVICE_UUID = UUID.fromString("885caa10-1230-4ef2-960f-c9ae53dc0001");
    private static final UUID WRITE_UUID   = UUID.fromString("885caa10-1230-4ef2-960f-c9ae53dc0002");
    private static final String NAME_PREFIX = "CarDash-Ambient";
    private static final int REQ_PERM = 100;
    private static final int REQ_ENABLE_BT = 101;

    private static final int COL_BLUE = Color.rgb(0, 120, 200);
    private static final int COL_AMBER = Color.rgb(238, 158, 0);
    private static final int COL_RED = Color.rgb(215, 48, 48);
    private static final int COL_GREEN = Color.rgb(0, 158, 96);
    private static final int COL_CYAN = Color.rgb(0, 150, 190);
    private static final int COL_GRAY = Color.rgb(78, 88, 98);

    private TextView tvStatus;
    private TextView tvHex;
    private TextView tvBrake;
    private TextView tvThrottle;
    private TextView tvSteer;
    private Button btnScan;
    private Button btnLeftTurn;
    private Button btnRightTurn;
    private Button btnHazard;
    private Button btnSteerLeft;
    private Button btnSteerRight;
    private Button btnSteerCenter;
    private Button btnAllOff;
    private SeekBar sbBrake;
    private SeekBar sbThrottle;
    private final Handler handler = new Handler(Looper.getMainLooper());

    private BluetoothAdapter bluetoothAdapter;
    private BluetoothLeScanner scanner;
    private BluetoothGatt bluetoothGatt;
    private volatile BluetoothGattCharacteristic writeCharacteristic;
    private volatile boolean connected = false;
    private boolean scanning = false;

    private boolean leftTurn = false;
    private boolean rightTurn = false;
    private boolean hazard = false;
    private int steer = 0;
    private int brake = 0;
    private int throttle = 0;
    private volatile byte[] currentPacket = buildPacket();

    private final Runnable sendLoop = new Runnable() {
        @Override
        public void run() {
            if (connected && writeCharacteristic != null) {
                writePacket(currentPacket);
            }
            handler.postDelayed(this, 200);
        }
    };

    private final ScanCallback scanCallback = new ScanCallback() {
        @Override
        public void onScanResult(int callbackType, ScanResult result) {
            BluetoothDevice device = result.getDevice();
            if (device == null) return;
            String name = null;
            try { name = device.getName(); } catch (SecurityException ignored) {}
            if (name == null && result.getScanRecord() != null) {
                name = result.getScanRecord().getDeviceName();
            }
            boolean nameOk = name != null && name.startsWith(NAME_PREFIX);
            boolean serviceOk = false;
            if (result.getScanRecord() != null) {
                List<ParcelUuid> uuids = result.getScanRecord().getServiceUuids();
                if (uuids != null) {
                    for (ParcelUuid pu : uuids) {
                        if (SERVICE_UUID.equals(pu.getUuid())) {
                            serviceOk = true;
                            break;
                        }
                    }
                }
            }
            if (!nameOk && !serviceOk) return;

            if (scanning) {
                scanning = false;
                try { scanner.stopScan(this); } catch (SecurityException ignored) {}
            }
            final String foundName = (name != null) ? name : NAME_PREFIX;
            runOnUiThread(() -> setStatus("发现 " + foundName + "，正在连接...", Color.rgb(0, 120, 200)));
            connectDevice(device);
        }

        @Override
        public void onScanFailed(int errorCode) {
            scanning = false;
            runOnUiThread(() -> setStatus("扫描失败，错误码 " + errorCode, Color.RED));
        }
    };

    private final BluetoothGattCallback gattCallback = new BluetoothGattCallback() {
        @Override
        public void onConnectionStateChange(BluetoothGatt gatt, int status, int newState) {
            if (newState == BluetoothProfile.STATE_CONNECTED) {
                runOnUiThread(() -> setStatus("蓝牙已连接，正在查找服务...", Color.rgb(0, 150, 70)));
                try { gatt.discoverServices(); } catch (SecurityException ignored) {}
            } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                connected = false;
                writeCharacteristic = null;
                runOnUiThread(() -> setStatus("蓝牙已断开，点“扫描并连接”重试", Color.rgb(180, 60, 60)));
                try { gatt.close(); } catch (Exception ignored) {}
            }
        }

        @Override
        public void onServicesDiscovered(BluetoothGatt gatt, int status) {
            if (status != BluetoothGatt.GATT_SUCCESS) {
                runOnUiThread(() -> setStatus("发现服务失败，status=" + status, Color.RED));
                return;
            }
            BluetoothGattService service = gatt.getService(SERVICE_UUID);
            if (service == null) {
                runOnUiThread(() -> setStatus("未找到服务 UUID", Color.RED));
                return;
            }
            BluetoothGattCharacteristic ch = service.getCharacteristic(WRITE_UUID);
            if (ch == null) {
                runOnUiThread(() -> setStatus("未找到写特征 UUID", Color.RED));
                return;
            }
            ch.setWriteType(BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE);
            writeCharacteristic = ch;
            connected = true;
            runOnUiThread(() -> {
                setStatus("蓝牙已连接，可以点击按钮或拖动滑块测试", Color.rgb(0, 150, 70));
                btnScan.setText("重新扫描并连接");
                Toast.makeText(MainActivity.this, "连接成功", Toast.LENGTH_SHORT).show();
            });
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        buildUi();

        BluetoothManager bm = (BluetoothManager) getSystemService(Context.BLUETOOTH_SERVICE);
        bluetoothAdapter = (bm != null) ? bm.getAdapter() : null;
        if (bluetoothAdapter == null) {
            setStatus("本机不支持蓝牙 BLE", Color.RED);
            btnScan.setEnabled(false);
        }

        refreshUi();
        handler.post(sendLoop);
    }

    private void buildUi() {
        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(Color.rgb(244, 247, 250));

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(16), dp(20), dp(16), dp(24));
        scroll.addView(root, new ScrollView.LayoutParams(
                ScrollView.LayoutParams.MATCH_PARENT, ScrollView.LayoutParams.WRAP_CONTENT));

        TextView title = new TextView(this);
        title.setText("实体氛围灯动效测试 V3");
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 25);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setTextColor(Color.rgb(18, 28, 38));
        title.setGravity(Gravity.CENTER);
        title.setPadding(0, 0, 0, dp(8));
        root.addView(title);

        tvStatus = new TextView(this);
        tvStatus.setText("未连接，点下方按钮扫描 CarDash-Ambient");
        tvStatus.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        tvStatus.setTextColor(Color.rgb(78, 88, 98));
        tvStatus.setGravity(Gravity.CENTER);
        tvStatus.setPadding(dp(8), dp(8), dp(8), dp(10));
        root.addView(tvStatus);

        btnScan = makeFullButton("扫描并连接 CarDash-Ambient", COL_BLUE);
        btnScan.setOnClickListener(v -> ensurePermissionsAndScan());
        root.addView(btnScan);

        tvHex = new TextView(this);
        tvHex.setTypeface(Typeface.MONOSPACE);
        tvHex.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        tvHex.setTextColor(Color.rgb(32, 82, 112));
        tvHex.setGravity(Gravity.CENTER);
        tvHex.setPadding(dp(6), dp(10), dp(6), dp(8));
        tvHex.setBackgroundColor(Color.rgb(230, 240, 246));
        LinearLayout.LayoutParams hexLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        hexLp.setMargins(0, dp(8), 0, dp(8));
        tvHex.setLayoutParams(hexLp);
        root.addView(tvHex);

        addSectionTitle(root, "转向灯 / 双闪");

        LinearLayout turnRow = makeRow();
        btnLeftTurn = makeRowButton("左转向：关", COL_AMBER);
        btnLeftTurn.setOnClickListener(v -> { leftTurn = !leftTurn; refreshUi(); });
        turnRow.addView(btnLeftTurn);

        btnRightTurn = makeRowButton("右转向：关", COL_AMBER);
        btnRightTurn.setOnClickListener(v -> { rightTurn = !rightTurn; refreshUi(); });
        turnRow.addView(btnRightTurn);
        root.addView(turnRow);

        LinearLayout hazardRow = makeRow();
        btnHazard = makeRowButton("双闪：关", COL_AMBER);
        btnHazard.setOnClickListener(v -> { hazard = !hazard; refreshUi(); });
        hazardRow.addView(btnHazard);

        btnAllOff = makeRowButton("全部关闭", COL_GRAY);
        btnAllOff.setOnClickListener(v -> {
            leftTurn = false;
            rightTurn = false;
            hazard = false;
            steer = 0;
            brake = 0;
            throttle = 0;
            sbBrake.setProgress(0);
            sbThrottle.setProgress(0);
            refreshUi();
            if (connected) Toast.makeText(this, "已全部关闭", Toast.LENGTH_SHORT).show();
        });
        hazardRow.addView(btnAllOff);
        root.addView(hazardRow);

        addSectionTitle(root, "方向盘随动");

        tvSteer = new TextView(this);
        tvSteer.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        tvSteer.setTextColor(Color.rgb(0, 130, 165));
        tvSteer.setGravity(Gravity.CENTER);
        tvSteer.setPadding(0, 0, 0, dp(4));
        root.addView(tvSteer);

        LinearLayout steerRow = makeRow();
        btnSteerLeft = makeRowButton("方向盘左打", COL_RED);
        btnSteerLeft.setOnClickListener(v -> {
            steer = (steer == -300) ? 0 : -300;
            refreshUi();
        });
        steerRow.addView(btnSteerLeft);

        btnSteerRight = makeRowButton("方向盘右打", COL_RED);
        btnSteerRight.setOnClickListener(v -> {
            steer = (steer == 300) ? 0 : 300;
            refreshUi();
        });
        steerRow.addView(btnSteerRight);
        root.addView(steerRow);

        btnSteerCenter = makeFullButton("方向盘回正", COL_CYAN);
        btnSteerCenter.setOnClickListener(v -> { steer = 0; refreshUi(); });
        LinearLayout.LayoutParams centerLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(48));
        centerLp.setMargins(0, dp(4), 0, dp(4));
        btnSteerCenter.setLayoutParams(centerLp);
        root.addView(btnSteerCenter);

        addSectionTitle(root, "刹车力度（0~100%）");
        tvBrake = new TextView(this);
        tvBrake.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        tvBrake.setTypeface(Typeface.DEFAULT_BOLD);
        tvBrake.setTextColor(Color.rgb(200, 35, 35));
        tvBrake.setGravity(Gravity.CENTER);
        root.addView(tvBrake);

        sbBrake = new SeekBar(this);
        sbBrake.setMax(100);
        sbBrake.setProgressTintList(ColorStateList.valueOf(COL_RED));
        sbBrake.setProgressBackgroundTintList(ColorStateList.valueOf(Color.rgb(220, 205, 205)));
        sbBrake.setLayoutParams(new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        sbBrake.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                brake = progress;
                tvBrake.setText("刹车：" + brake + "%");
                updatePacketAndMaybeSend();
            }
            @Override public void onStartTrackingTouch(SeekBar seekBar) {}
            @Override public void onStopTrackingTouch(SeekBar seekBar) {}
        });
        root.addView(sbBrake);

        addSectionTitle(root, "油门力度（0~100%）");
        tvThrottle = new TextView(this);
        tvThrottle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        tvThrottle.setTypeface(Typeface.DEFAULT_BOLD);
        tvThrottle.setTextColor(Color.rgb(0, 150, 90));
        tvThrottle.setGravity(Gravity.CENTER);
        root.addView(tvThrottle);

        sbThrottle = new SeekBar(this);
        sbThrottle.setMax(100);
        sbThrottle.setProgressTintList(ColorStateList.valueOf(COL_GREEN));
        sbThrottle.setProgressBackgroundTintList(ColorStateList.valueOf(Color.rgb(205, 225, 215)));
        sbThrottle.setLayoutParams(new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        sbThrottle.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                throttle = progress;
                tvThrottle.setText("油门：" + throttle + "%");
                updatePacketAndMaybeSend();
            }
            @Override public void onStartTrackingTouch(SeekBar seekBar) {}
            @Override public void onStopTrackingTouch(SeekBar seekBar) {}
        });
        root.addView(sbThrottle);

        TextView hint = new TextView(this);
        hint.setText("连接成功后每 200ms 发送当前组合包；转向、方向盘、刹车、油门可同时叠加测试，测试完点“全部关闭”。");
        hint.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        hint.setTextColor(Color.rgb(105, 116, 126));
        hint.setPadding(dp(4), dp(14), dp(4), 0);
        root.addView(hint);

        setContentView(scroll);
    }

    private void addSectionTitle(LinearLayout root, String text) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        tv.setTypeface(Typeface.DEFAULT_BOLD);
        tv.setTextColor(Color.rgb(35, 48, 60));
        tv.setPadding(dp(2), dp(14), dp(2), dp(4));
        root.addView(tv);
    }

    private LinearLayout makeRow() {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        row.setLayoutParams(lp);
        return row;
    }

    private Button makeFullButton(String text, int bgColor) {
        Button b = new Button(this);
        b.setText(text);
        b.setAllCaps(false);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        b.setTextColor(Color.WHITE);
        b.setBackgroundColor(bgColor);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(50));
        lp.setMargins(0, dp(4), 0, dp(4));
        b.setLayoutParams(lp);
        return b;
    }

    private Button makeRowButton(String text, int color) {
        Button b = new Button(this);
        b.setText(text);
        b.setAllCaps(false);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        b.setTextColor(Color.WHITE);
        b.setBackgroundColor(color);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(50), 1f);
        lp.setMargins(dp(3), dp(4), dp(3), dp(4));
        b.setLayoutParams(lp);
        return b;
    }

    private void styleToggle(Button b, boolean on, int activeColor) {
        b.setBackgroundColor(on ? activeColor : COL_GRAY);
        b.setAlpha(on ? 1.0f : 0.82f);
    }

    private void refreshUi() {
        btnLeftTurn.setText(leftTurn ? "左转向：开" : "左转向：关");
        styleToggle(btnLeftTurn, leftTurn, COL_AMBER);
        btnRightTurn.setText(rightTurn ? "右转向：开" : "右转向：关");
        styleToggle(btnRightTurn, rightTurn, COL_AMBER);
        btnHazard.setText(hazard ? "双闪：开" : "双闪：关");
        styleToggle(btnHazard, hazard, COL_AMBER);

        styleToggle(btnSteerLeft, steer == -300, COL_RED);
        styleToggle(btnSteerRight, steer == 300, COL_RED);
        btnSteerLeft.setText(steer == -300 ? "左打中 (-300)" : "方向盘左打");
        btnSteerRight.setText(steer == 300 ? "右打中 (+300)" : "方向盘右打");
        if (steer < 0) tvSteer.setText("方向盘：左转 -300");
        else if (steer > 0) tvSteer.setText("方向盘：右转 +300");
        else tvSteer.setText("方向盘：回正 0");

        tvBrake.setText("刹车：" + brake + "%");
        tvThrottle.setText("油门：" + throttle + "%");
        updatePacketAndMaybeSend();
    }

    private void updatePacketAndMaybeSend() {
        currentPacket = buildPacket();
        if (tvHex != null) tvHex.setText("当前发送包\n" + toHex(currentPacket));
        if (connected && writeCharacteristic != null) writePacket(currentPacket);
    }

    private byte[] buildPacket() {
        byte[] p = new byte[10];
        p[0] = (byte) 0xA2;
        int flags = 0;
        if (hazard) flags |= 0x01;
        boolean anyTurn = leftTurn || rightTurn || hazard;
        if (anyTurn) flags |= 0x02;
        if (brake > 0) flags |= 0x10;
        if (throttle > 0) flags |= 0x20;
        p[1] = (byte) flags;
        int side = 0;
        if (leftTurn || hazard) side |= 0x01;
        if (rightTurn || hazard) side |= 0x02;
        p[2] = (byte) side;
        p[3] = (byte) (steer & 0xFF);
        p[4] = (byte) ((steer >> 8) & 0xFF);
        p[5] = (byte) brake;
        p[6] = (byte) throttle;
        return p;
    }

    private void ensurePermissionsAndScan() {
        if (bluetoothAdapter == null) return;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            if (checkSelfPermission(Manifest.permission.BLUETOOTH_SCAN) != PackageManager.PERMISSION_GRANTED ||
                checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED) {
                requestPermissions(new String[]{
                        Manifest.permission.BLUETOOTH_SCAN,
                        Manifest.permission.BLUETOOTH_CONNECT
                }, REQ_PERM);
                return;
            }
        } else {
            if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
                requestPermissions(new String[]{Manifest.permission.ACCESS_FINE_LOCATION}, REQ_PERM);
                return;
            }
        }
        startScan();
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == REQ_PERM) {
            boolean ok = grantResults.length > 0;
            for (int r : grantResults) if (r != PackageManager.PERMISSION_GRANTED) ok = false;
            if (ok) startScan();
            else setStatus("缺少蓝牙权限，无法扫描", Color.RED);
        }
    }

    private void startScan() {
        if (bluetoothAdapter == null) return;
        if (!bluetoothAdapter.isEnabled()) {
            setStatus("请先打开蓝牙", Color.rgb(200, 120, 0));
            try {
                startActivityForResult(new Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE), REQ_ENABLE_BT);
            } catch (Exception ignored) {}
            return;
        }
        closeGatt();
        connected = false;
        writeCharacteristic = null;
        try {
            scanner = bluetoothAdapter.getBluetoothLeScanner();
            if (scanner == null) {
                setStatus("获取 BLE 扫描器失败", Color.RED);
                return;
            }
            scanning = true;
            setStatus("正在扫描 CarDash-Ambient...", Color.rgb(0, 120, 200));
            ScanSettings settings = new ScanSettings.Builder()
                    .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY)
                    .build();
            scanner.startScan(null, settings, scanCallback);
            handler.postDelayed(() -> {
                if (scanning) {
                    scanning = false;
                    try { scanner.stopScan(scanCallback); } catch (Exception ignored) {}
                    setStatus("10 秒内没找到设备，确认固件已烧录并上电后重试", Color.rgb(180, 80, 0));
                }
            }, 10000);
        } catch (SecurityException e) {
            scanning = false;
            setStatus("没有蓝牙扫描权限", Color.RED);
        }
    }

    private void connectDevice(BluetoothDevice device) {
        try {
            bluetoothGatt = device.connectGatt(this, false, gattCallback, BluetoothDevice.TRANSPORT_LE);
        } catch (SecurityException e) {
            setStatus("没有蓝牙连接权限", Color.RED);
        }
    }

    private void writePacket(byte[] data) {
        BluetoothGatt gatt = bluetoothGatt;
        BluetoothGattCharacteristic ch = writeCharacteristic;
        if (gatt == null || ch == null || !connected || data == null) return;
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                gatt.writeCharacteristic(ch, data, BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE);
            } else {
                ch.setWriteType(BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE);
                ch.setValue(data);
                gatt.writeCharacteristic(ch);
            }
        } catch (SecurityException ignored) {
        } catch (Exception ignored) {
        }
    }

    private void closeGatt() {
        if (bluetoothGatt != null) {
            try { bluetoothGatt.disconnect(); } catch (Exception ignored) {}
            try { bluetoothGatt.close(); } catch (Exception ignored) {}
            bluetoothGatt = null;
        }
    }

    private void setStatus(String text, int color) {
        if (tvStatus != null) {
            tvStatus.setText(text);
            tvStatus.setTextColor(color);
        }
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        handler.removeCallbacks(sendLoop);
        if (scanning && scanner != null) {
            scanning = false;
            try { scanner.stopScan(scanCallback); } catch (Exception ignored) {}
        }
        connected = false;
        closeGatt();
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_ENABLE_BT && resultCode == RESULT_OK) {
            ensurePermissionsAndScan();
        }
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    private static String toHex(byte[] data) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < data.length; i++) {
            if (i > 0) sb.append(' ');
            sb.append(String.format(Locale.US, "%02X", data[i] & 0xFF));
        }
        return sb.toString();
    }
}
