/*
 * SPDX-License-Identifier: GPL-3.0-only
 * MuseScore-Studio-CLA-applies
 */
package org.musescore.studio;

import android.Manifest;
import android.app.Activity;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothManager;
import android.bluetooth.le.BluetoothLeScanner;
import android.bluetooth.le.ScanCallback;
import android.bluetooth.le.ScanFilter;
import android.bluetooth.le.ScanResult;
import android.bluetooth.le.ScanSettings;
import android.content.Context;
import android.media.midi.MidiDevice;
import android.media.midi.MidiDeviceInfo;
import android.media.midi.MidiInputPort;
import android.media.midi.MidiManager;
import android.media.midi.MidiOutputPort;
import android.media.midi.MidiReceiver;
import android.os.Handler;
import android.os.Looper;
import android.os.Build;
import android.os.ParcelUuid;
import android.util.Base64;
import android.content.pm.PackageManager;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.ConcurrentHashMap;

/** JNI-facing adapter for Android's system MIDI service. */
public final class MidiBridge {
    private static final Handler handler = new Handler(Looper.getMainLooper());
    private static final ConcurrentLinkedQueue<byte[]> incoming = new ConcurrentLinkedQueue<>();
    private static final ConcurrentLinkedQueue<byte[]> outgoing = new ConcurrentLinkedQueue<>();
    private static final UUID midiBleUuid = UUID.fromString("03B80E5A-EDE8-4B33-A751-6CE34EC4C700");
    private static final Map<String, BluetoothDevice> scannedBluetoothDevices = new ConcurrentHashMap<>();

    private static Activity activity;
    private static MidiManager manager;
    private static MidiDevice receivingDevice;
    private static MidiOutputPort receivingPort;
    private static MidiDevice sendingDevice;
    private static MidiInputPort sendingPort;
    private static String receivingDeviceToken = "";
    private static String sendingDeviceToken = "";
    private static boolean receivingOpenRequest;
    private static boolean sendingOpenRequest;
    private static boolean permissionRequestPending;
    private static BluetoothLeScanner bluetoothScanner;
    private static ScanCallback bluetoothScanCallback;

    private MidiBridge() { }

    public static synchronized void initialize(Context context) {
        if (context == null) {
            return;
        }
        if (context instanceof Activity) {
            activity = (Activity) context;
        }
        if (manager == null) {
            manager = (MidiManager) context.getApplicationContext().getSystemService(Context.MIDI_SERVICE);
        }
    }

    /** Each line is type|device token, input count, output count, and base64 UTF-8 name. */
    public static synchronized String devices() {
        if (manager == null) {
            return "";
        }
        StringBuilder result = new StringBuilder();
        for (MidiDeviceInfo info : manager.getDevices()) {
            if (info.getInputPortCount() == 0 && info.getOutputPortCount() == 0) {
                continue;
            }
            if (result.length() > 0) {
                result.append('\n');
            }
            String name = String.valueOf(info.getProperties().getString(MidiDeviceInfo.PROPERTY_NAME));
            String encoded = Base64.encodeToString(name.getBytes(StandardCharsets.UTF_8), Base64.NO_WRAP);
            result.append("m|").append(info.getId()).append('\t')
                  .append(info.getInputPortCount()).append('\t')
                  .append(info.getOutputPortCount()).append('\t')
                  .append(encoded);
        }
        for (Map.Entry<String, BluetoothDevice> entry : scannedBluetoothDevices.entrySet()) {
            if (result.length() > 0) {
                result.append('\n');
            }
            String name = bluetoothDeviceName(entry.getValue());
            String encoded = Base64.encodeToString(name.getBytes(StandardCharsets.UTF_8), Base64.NO_WRAP);
            result.append("b|").append(entry.getKey()).append("\t1\t1\t").append(encoded);
        }
        return result.toString();
    }

    /** Scan for standard BLE MIDI devices after the user selects the scan row in MIDI preferences. */
    public static synchronized boolean scanBluetooth() {
        if (manager == null) {
            return false;
        }
        if (!hasBluetoothPermissions()) {
            requestBluetoothPermissions();
            return true;
        }
        return startBluetoothScan();
    }

    /** Open an external device output port for app input, or input port for app output. */
    public static synchronized boolean open(String deviceToken, int portNumber, boolean appReceives) {
        if (manager == null || portNumber < 0) {
            return false;
        }
        if (appReceives) {
            closeReceiving();
            receivingDeviceToken = deviceToken;
            receivingOpenRequest = true;
        } else {
            closeSending();
            sendingDeviceToken = deviceToken;
            sendingOpenRequest = true;
        }
        boolean isBluetooth = deviceToken.startsWith("b|");
        int deviceId = parseMidiDeviceId(deviceToken);
        MidiDeviceInfo info = isBluetooth ? null : findDevice(deviceId);
        int portCount = info == null ? 0 : (appReceives ? info.getOutputPortCount() : info.getInputPortCount());
        if ((!isBluetooth && (info == null || portNumber >= portCount)) || (isBluetooth && portNumber != 0)) {
            if (appReceives) {
                receivingOpenRequest = false;
                receivingDeviceToken = "";
            } else {
                sendingOpenRequest = false;
                sendingDeviceToken = "";
            }
            return false;
        }
        final int requestedPort = portNumber;
        final String requestedToken = deviceToken;
        MidiManager.OnDeviceOpenedListener listener = device -> {
            synchronized (MidiBridge.class) {
                if (device == null) {
                    if (appReceives) {
                        if (receivingOpenRequest && receivingDeviceToken.equals(requestedToken)) {
                            closeReceiving();
                        }
                    } else if (sendingOpenRequest && sendingDeviceToken.equals(requestedToken)) {
                        closeSending();
                    }
                    return;
                }
                if (appReceives) {
                    if (!receivingOpenRequest || !receivingDeviceToken.equals(requestedToken)) {
                        safeCloseDevice(device);
                        return;
                    }
                    MidiOutputPort port = device.openOutputPort(requestedPort);
                    if (port == null) {
                        safeCloseDevice(device);
                        closeReceiving();
                        return;
                    }
                    receivingDevice = device;
                    receivingPort = port;
                    receivingOpenRequest = false;
                    try {
                        port.connect(new MidiReceiver() {
                            @Override
                            public void onSend(byte[] data, int offset, int count, long timestamp) {
                                if (count <= 0) {
                                    return;
                                }
                                byte[] copy = new byte[count];
                                System.arraycopy(data, offset, copy, 0, count);
                                incoming.offer(copy);
                            }
                        });
                    } catch (Exception exception) {
                        closeReceiving();
                    }
                } else {
                    if (!sendingOpenRequest || !sendingDeviceToken.equals(requestedToken)) {
                        safeCloseDevice(device);
                        return;
                    }
                    MidiInputPort port = device.openInputPort(requestedPort);
                    if (port == null) {
                        safeCloseDevice(device);
                        closeSending();
                        return;
                    }
                    sendingDevice = device;
                    sendingPort = port;
                    sendingOpenRequest = false;
                    flushOutgoing();
                }
            }
        };
        try {
            if (isBluetooth) {
                BluetoothDevice bluetoothDevice = scannedBluetoothDevices.get(deviceToken.substring(2));
                if (bluetoothDevice == null) {
                    clearOpenRequest(appReceives);
                    return false;
                }
                manager.openBluetoothDevice(bluetoothDevice, listener, handler);
            } else {
                manager.openDevice(info, listener, handler);
            }
        } catch (RuntimeException exception) {
            if (appReceives && receivingOpenRequest && receivingDeviceToken.equals(requestedToken)) {
                closeReceiving();
            } else if (!appReceives && sendingOpenRequest && sendingDeviceToken.equals(requestedToken)) {
                closeSending();
            }
            return false;
        }
        return true;
    }

    public static synchronized boolean isOpen(boolean appReceives) {
        return appReceives ? receivingPort != null || receivingOpenRequest
                           : sendingPort != null || sendingOpenRequest;
    }

    public static synchronized String poll() {
        byte[] data = incoming.poll();
        return data == null ? "" : Base64.encodeToString(data, Base64.NO_WRAP);
    }

    public static synchronized boolean send(String encoded) {
        if (encoded == null || encoded.isEmpty()) {
            return false;
        }
        try {
            byte[] data = Base64.decode(encoded, Base64.NO_WRAP);
            if (sendingPort == null) {
                if (sendingOpenRequest) {
                    outgoing.offer(data);
                    return true;
                }
                return false;
            }
            sendingPort.send(data, 0, data.length);
            return true;
        } catch (Exception exception) {
            closeSending();
            return false;
        }
    }

    public static synchronized void close(boolean appReceives) {
        if (appReceives) {
            closeReceiving();
        } else {
            closeSending();
        }
    }

    private static MidiDeviceInfo findDevice(int id) {
        for (MidiDeviceInfo info : manager.getDevices()) {
            if (info.getId() == id) {
                return info;
            }
        }
        return null;
    }

    private static int parseMidiDeviceId(String token) {
        if (!token.startsWith("m|")) {
            return -1;
        }
        try {
            return Integer.parseInt(token.substring(2));
        } catch (NumberFormatException ignored) {
            return -1;
        }
    }

    private static String bluetoothDeviceName(BluetoothDevice device) {
        try {
            String name = device.getName();
            return name == null || name.isEmpty() ? "Bluetooth MIDI device" : name;
        } catch (SecurityException ignored) {
            return "Bluetooth MIDI device";
        }
    }

    private static boolean hasBluetoothPermissions() {
        if (activity == null) {
            return false;
        }
        if (Build.VERSION.SDK_INT >= 31) {
            return activity.checkSelfPermission(Manifest.permission.BLUETOOTH_SCAN) == PackageManager.PERMISSION_GRANTED
                    && activity.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED;
        }
        return activity.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED;
    }

    private static void requestBluetoothPermissions() {
        if (activity == null || permissionRequestPending) {
            return;
        }
        permissionRequestPending = true;
        String[] permissions = Build.VERSION.SDK_INT >= 31
                ? new String[] { Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT }
                : new String[] { Manifest.permission.ACCESS_FINE_LOCATION };
        Activity currentActivity = activity;
        currentActivity.runOnUiThread(() -> currentActivity.requestPermissions(permissions, 4872));
        retryBluetoothScanForPermission(0);
    }

    private static void retryBluetoothScanForPermission(int attempt) {
        if (hasBluetoothPermissions()) {
            synchronized (MidiBridge.class) {
                permissionRequestPending = false;
                startBluetoothScan();
            }
            return;
        }
        if (attempt >= 60) {
            permissionRequestPending = false;
            return;
        }
        handler.postDelayed(() -> retryBluetoothScanForPermission(attempt + 1), 500);
    }

    private static synchronized boolean startBluetoothScan() {
        if (activity == null || bluetoothScanCallback != null) {
            return bluetoothScanCallback != null;
        }
        BluetoothManager bluetoothManager = (BluetoothManager) activity.getSystemService(Context.BLUETOOTH_SERVICE);
        BluetoothAdapter adapter = bluetoothManager == null ? null : bluetoothManager.getAdapter();
        if (adapter == null || !adapter.isEnabled()) {
            return false;
        }
        bluetoothScanner = adapter == null ? null : adapter.getBluetoothLeScanner();
        if (bluetoothScanner == null) {
            return false;
        }
        scannedBluetoothDevices.clear();
        bluetoothScanCallback = new ScanCallback() {
            @Override
            public void onScanResult(int callbackType, ScanResult result) {
                BluetoothDevice device = result.getDevice();
                if (device != null) {
                    try {
                        scannedBluetoothDevices.put(device.getAddress(), device);
                    } catch (SecurityException ignored) { }
                }
            }

            @Override
            public void onScanFailed(int errorCode) {
                stopBluetoothScan();
            }
        };
        List<ScanFilter> filters = Collections.singletonList(
                new ScanFilter.Builder().setServiceUuid(new ParcelUuid(midiBleUuid)).build());
        ScanSettings settings = new ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build();
        try {
            bluetoothScanner.startScan(filters, settings, bluetoothScanCallback);
            handler.postDelayed(MidiBridge::stopBluetoothScan, 30000);
            return true;
        } catch (RuntimeException exception) {
            bluetoothScanCallback = null;
            bluetoothScanner = null;
            return false;
        }
    }

    private static synchronized void stopBluetoothScan() {
        if (bluetoothScanner == null || bluetoothScanCallback == null) {
            return;
        }
        try {
            bluetoothScanner.stopScan(bluetoothScanCallback);
        } catch (SecurityException ignored) { }
        bluetoothScanCallback = null;
    }

    private static void flushOutgoing() {
        byte[] data;
        try {
            while (sendingPort != null && (data = outgoing.poll()) != null) {
                sendingPort.send(data, 0, data.length);
            }
        } catch (Exception exception) {
            outgoing.clear();
            closeSending();
        }
    }

    private static void safeCloseDevice(MidiDevice device) {
        try {
            device.close();
        } catch (Exception ignored) { }
    }

    private static void clearOpenRequest(boolean appReceives) {
        if (appReceives) {
            receivingOpenRequest = false;
            receivingDeviceToken = "";
        } else {
            sendingOpenRequest = false;
            sendingDeviceToken = "";
        }
    }

    private static void closeReceiving() {
        receivingOpenRequest = false;
        receivingDeviceToken = "";
        if (receivingPort != null) {
            try {
                receivingPort.close();
            } catch (Exception ignored) { }
            receivingPort = null;
        }
        if (receivingDevice != null) {
            try {
                receivingDevice.close();
            } catch (Exception ignored) { }
            receivingDevice = null;
        }
        incoming.clear();
    }

    private static void closeSending() {
        sendingOpenRequest = false;
        sendingDeviceToken = "";
        if (sendingPort != null) {
            try {
                sendingPort.close();
            } catch (Exception ignored) { }
            sendingPort = null;
        }
        if (sendingDevice != null) {
            try {
                sendingDevice.close();
            } catch (Exception ignored) { }
            sendingDevice = null;
        }
        outgoing.clear();
    }
}
