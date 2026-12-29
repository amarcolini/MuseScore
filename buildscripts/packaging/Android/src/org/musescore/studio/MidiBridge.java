/*
 * SPDX-License-Identifier: GPL-3.0-only
 * MuseScore-Studio-CLA-applies
 */
package org.musescore.studio;

import android.content.Context;
import android.media.midi.MidiDevice;
import android.media.midi.MidiDeviceInfo;
import android.media.midi.MidiInputPort;
import android.media.midi.MidiManager;
import android.media.midi.MidiOutputPort;
import android.media.midi.MidiReceiver;
import android.os.Handler;
import android.os.Looper;
import android.util.Base64;

import java.nio.charset.StandardCharsets;
import java.util.concurrent.ConcurrentLinkedQueue;

/** JNI-facing adapter for Android's system MIDI service. */
public final class MidiBridge {
    private static final Handler handler = new Handler(Looper.getMainLooper());
    private static final ConcurrentLinkedQueue<byte[]> incoming = new ConcurrentLinkedQueue<>();

    private static MidiManager manager;
    private static MidiDevice receivingDevice;
    private static MidiOutputPort receivingPort;
    private static MidiDevice sendingDevice;
    private static MidiInputPort sendingPort;
    private static int receivingDeviceId = -1;
    private static int sendingDeviceId = -1;
    private static boolean receivingOpenRequest;
    private static boolean sendingOpenRequest;

    private MidiBridge() { }

    public static synchronized void initialize(Context context) {
        if (manager == null && context != null) {
            manager = (MidiManager) context.getApplicationContext().getSystemService(Context.MIDI_SERVICE);
        }
    }

    /** Each line is device id, input port count, output port count, and base64 UTF-8 name. */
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
            result.append(info.getId()).append('\t')
                  .append(info.getInputPortCount()).append('\t')
                  .append(info.getOutputPortCount()).append('\t')
                  .append(encoded);
        }
        return result.toString();
    }

    /** Open an external device output port for app input, or input port for app output. */
    public static synchronized boolean open(int deviceId, int portNumber, boolean appReceives) {
        if (manager == null || portNumber < 0) {
            return false;
        }
        if (appReceives) {
            closeReceiving();
            receivingDeviceId = deviceId;
            receivingOpenRequest = true;
        } else {
            closeSending();
            sendingDeviceId = deviceId;
            sendingOpenRequest = true;
        }
        MidiDeviceInfo info = findDevice(deviceId);
        int portCount = info == null ? 0 : (appReceives ? info.getOutputPortCount() : info.getInputPortCount());
        if (info == null || portNumber >= portCount) {
            if (appReceives) {
                receivingOpenRequest = false;
            } else {
                sendingOpenRequest = false;
            }
            return false;
        }
        final int requestedPort = portNumber;
        manager.openDevice(info, device -> {
            synchronized (MidiBridge.class) {
                if (device == null) {
                    clearOpenRequest(appReceives);
                    return;
                }
                if (appReceives) {
                    if (!receivingOpenRequest || receivingDeviceId != deviceId) {
                        safeCloseDevice(device);
                        return;
                    }
                    MidiOutputPort port = device.openOutputPort(requestedPort);
                    if (port == null) {
                        receivingOpenRequest = false;
                        safeCloseDevice(device);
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
                    if (!sendingOpenRequest || sendingDeviceId != deviceId) {
                        safeCloseDevice(device);
                        return;
                    }
                    MidiInputPort port = device.openInputPort(requestedPort);
                    if (port == null) {
                        sendingOpenRequest = false;
                        safeCloseDevice(device);
                        return;
                    }
                    sendingDevice = device;
                    sendingPort = port;
                    sendingOpenRequest = false;
                }
            }
        }, handler);
        return true;
    }

    public static synchronized boolean isOpen(boolean appReceives) {
        return appReceives ? receivingPort != null : sendingPort != null;
    }

    public static synchronized String poll() {
        byte[] data = incoming.poll();
        return data == null ? "" : Base64.encodeToString(data, Base64.NO_WRAP);
    }

    public static synchronized boolean send(String encoded) {
        if (sendingPort == null || encoded == null || encoded.isEmpty()) {
            return false;
        }
        try {
            byte[] data = Base64.decode(encoded, Base64.NO_WRAP);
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

    private static void safeCloseDevice(MidiDevice device) {
        try {
            device.close();
        } catch (Exception ignored) { }
    }

    private static void clearOpenRequest(boolean appReceives) {
        if (appReceives) {
            receivingOpenRequest = false;
            receivingDeviceId = -1;
        } else {
            sendingOpenRequest = false;
            sendingDeviceId = -1;
        }
    }

    private static void closeReceiving() {
        receivingOpenRequest = false;
        receivingDeviceId = -1;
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
        sendingDeviceId = -1;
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
    }
}
