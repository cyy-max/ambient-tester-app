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

    private static final byte[] PKT_OFF = hex("A2 00 00 00 00 00 00 00 00 00");
    private static final byte[] PKT_LEFT_TURN = hex("A2 02 01 00 00 00 00 00 00 00");
    private static final byte[] PKT_RIGHT_TURN = hex("A2 02 02 00 00 00 00 00 00 00");
    private static final byte[] PKT_STEER_LEFT = hex("A2 00 00 D4 FE 00 00 00 00 00");
    private static final byte[] PKT_STEER_RIGHT = hex("A2 00 00 2C 01 00 00 00 00 00");

    private TextView tvStatus;
    private TextView tvAction;
    private Button btnScan;
    private final Handler handler = new Handler(Looper.getMainLooper());

    private BluetoothAdapter bluetoothAdapter;
    private BluetoothLeScanner scanner;
    private BluetoothGatt bluetoothGatt;
    private volatile BluetoothGattCharacteristic writeCharacteristic;
    private volatile boolean connected = false;
    private boolean scanning = false;
    private volatile byte[] currentPacket = null;

    private final Runnable sendLoop = new Runnable() {
        @Override
        public void run() {
            if (connected && writeCharacteristic != null && currentPacket != null) {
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
                        if (SERVICE_UUID.equals(pu.getUuid())) { serviceOk = true; break; }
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
                setStatus("蓝牙已连接，可以点击测试按钮", Color.rgb(0, 150, 70));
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

        handler.post(sendLoop);
    }

    private void buildUi() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setGravity(Gravity.CENTER_HORIZONTAL);
        root.setPadding(dp(18), dp(24), dp(18), dp(18));
        root.setBackgroundColor(Color.rgb(246, 248, 250));

        TextView title = new TextView(this);
        title.setText("实体氛围灯测试");
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 26);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setTextColor(Color.rgb(20, 30, 40));
        title.setPadding(0, 0, 0, dp(10));
        root.addView(title);

        tvStatus = new TextView(this);
        tvStatus.setText("未连接，点下方按钮扫描 CarDash-Ambient");
        tvStatus.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        tvStatus.setTextColor(Color.rgb(80, 90, 100));
        tvStatus.setGravity(Gravity.CENTER);
        tvStatus.setPadding(dp(8), dp(10), dp(8), dp(10));
        root.addView(tvStatus);

        tvAction = new TextView(this);
        tvAction.setText("当前输出：无");
        tvAction.setTextSize(TypedValue.COMPLEX_UNIT_SP, 18);
        tvAction.setTypeface(Typeface.DEFAULT_BOLD);
        tvAction.setTextColor(Color.rgb(0, 100, 160));
        tvAction.setGravity(Gravity.CENTER);
        tvAction.setPadding(dp(8), dp(4), dp(8), dp(12));
        root.addView(tvAction);

        btnScan = makeButton("扫描并连接 CarDash-Ambient", Color.rgb(0, 120, 200));
        btnScan.setOnClickListener(v -> ensurePermissionsAndScan());
        root.addView(btnScan);

        addActionButton(root, "左转向（左半黄）", PKT_LEFT_TURN, "左转向", Color.rgb(240, 170, 0));
        addActionButton(root, "右转向（右半黄）", PKT_RIGHT_TURN, "右转向", Color.rgb(240, 170, 0));
        addActionButton(root, "方向盘左转（左侧红）", PKT_STEER_LEFT, "方向盘左转 -300", Color.rgb(220, 50, 50));
        addActionButton(root, "方向盘右转（右侧红）", PKT_STEER_RIGHT, "方向盘右转 +300", Color.rgb(220, 50, 50));
        addActionButton(root, "全部关闭", PKT_OFF, "关闭", Color.rgb(90, 100, 110));

        TextView hint = new TextView(this);
        hint.setText("连接成功后点击按钮会每 200ms 持续发送对应协议包，和原 App 输出一致；测试完点“全部关闭”。");
        hint.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        hint.setTextColor(Color.rgb(110, 120, 130));
        hint.setPadding(dp(6), dp(14), dp(6), 0);
        root.addView(hint);

        setContentView(root);
    }

    private Button makeButton(String text, int bgColor) {
        Button b = new Button(this);
        b.setText(text);
        b.setAllCaps(false);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 18);
        b.setTextColor(Color.WHITE);
        b.setBackgroundColor(bgColor);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(54));
        lp.setMargins(0, dp(6), 0, dp(6));
        b.setLayoutParams(lp);
        return b;
    }

    private void addActionButton(LinearLayout root, String label, final byte[] packet, final String action, int color) {
        Button b = makeButton(label, color);
        b.setOnClickListener(v -> selectAction(packet, action));
        root.addView(b);
    }

    private void selectAction(byte[] packet, String action) {
        currentPacket = packet;
        tvAction.setText("当前输出：" + action + "\nHEX: " + toHex(packet));
        if (!connected) {
            Toast.makeText(this, "蓝牙还没连接，连接后会自动发送", Toast.LENGTH_SHORT).show();
        } else {
            writePacket(packet);
        }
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
        if (gatt == null || ch == null || !connected) return;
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

    private static byte[] hex(String s) {
        String[] parts = s.trim().split("\\s+");
        byte[] out = new byte[parts.length];
        for (int i = 0; i < parts.length; i++) {
            out[i] = (byte) Integer.parseInt(parts[i], 16);
        }
        return out;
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
