package com.cardash.launcher;

import android.annotation.SuppressLint;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothSocket;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.UUID;

/**
 * Lightweight Bluetooth Classic (SPP) reader for standard ELM327 OBD-II adapters.
 */
public class ObdManager {

    private static final UUID SPP_UUID =
            UUID.fromString("00001101-0000-1000-8000-00805F9B34FB");

    public interface Listener {
        void onConnected(String deviceName);
        void onDisconnected(String reason);
        void onTelemetry(Integer rpm, Integer speedKmh, Integer coolantC,
                         Float batteryV, Integer throttlePct);
    }

    private final Listener listener;
    private volatile boolean running = false;
    private Thread worker;
    private BluetoothSocket socket;

    public ObdManager(Listener listener) {
        this.listener = listener;
    }

    public boolean isRunning() {
        return running;
    }

    @SuppressLint("MissingPermission")
    public void connect(String deviceAddress) {
        disconnect();
        running = true;

        worker = new Thread(() -> {
            BluetoothAdapter adapter = BluetoothAdapter.getDefaultAdapter();
            if (adapter == null) {
                listener.onDisconnected("No Bluetooth");
                running = false;
                return;
            }
            try {
                BluetoothDevice device = adapter.getRemoteDevice(deviceAddress);
                adapter.cancelDiscovery();
                socket = device.createRfcommSocketToServiceRecord(SPP_UUID);
                socket.connect();

                OutputStream out = socket.getOutputStream();
                InputStream in = socket.getInputStream();

                // Initialize ELM327 adapter
                sendCommand(out, in, "ATZ");
                sendCommand(out, in, "ATE0");
                sendCommand(out, in, "ATL0");
                sendCommand(out, in, "ATS0");
                sendCommand(out, in, "ATSP0");

                listener.onConnected(device.getName() != null ? device.getName() : "ELM327");

                while (running) {
                    Integer rpm = parseRpm(sendCommand(out, in, "010C"));
                    Integer speed = parseSingleByte(sendCommand(out, in, "010D"), "410D");
                    Integer coolantRaw = parseSingleByte(sendCommand(out, in, "0105"), "4105");
                    Integer coolant = coolantRaw != null ? coolantRaw - 40 : null;
                    Float voltage = parseVoltage(sendCommand(out, in, "ATRV"));
                    Integer throttleRaw = parseSingleByte(sendCommand(out, in, "0111"), "4111");
                    Integer throttle = throttleRaw != null ? (throttleRaw * 100) / 255 : null;

                    listener.onTelemetry(rpm, speed, coolant, voltage, throttle);
                    Thread.sleep(500);
                }
            } catch (Exception e) {
                if (running) {
                    listener.onDisconnected("Disconnected");
                }
            } finally {
                closeSocket();
                running = false;
            }
        });
        worker.start();
    }

    public void disconnect() {
        running = false;
        closeSocket();
        if (worker != null) {
            worker.interrupt();
            worker = null;
        }
    }

    private void closeSocket() {
        if (socket != null) {
            try {
                socket.close();
            } catch (IOException ignored) {
            }
            socket = null;
        }
    }

    private String sendCommand(OutputStream out, InputStream in, String cmd) throws IOException {
        out.write((cmd + "\r").getBytes());
        out.flush();

        StringBuilder sb = new StringBuilder();
        long start = System.currentTimeMillis();
        while (System.currentTimeMillis() - start < 1200) {
            if (in.available() > 0) {
                int c = in.read();
                if (c == -1 || c == '>') break;
                sb.append((char) c);
            } else {
                try {
                    Thread.sleep(20);
                } catch (InterruptedException e) {
                    break;
                }
            }
        }
        return sb.toString().replaceAll("\\s+", "").toUpperCase();
    }

    private Integer parseRpm(String resp) {
        int idx = resp.indexOf("410C");
        if (idx < 0 || resp.length() < idx + 8) return null;
        try {
            int a = Integer.parseInt(resp.substring(idx + 4, idx + 6), 16);
            int b = Integer.parseInt(resp.substring(idx + 6, idx + 8), 16);
            return ((a * 256) + b) / 4;
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private Integer parseSingleByte(String resp, String header) {
        int idx = resp.indexOf(header);
        if (idx < 0 || resp.length() < idx + 6) return null;
        try {
            return Integer.parseInt(resp.substring(idx + 4, idx + 6), 16);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private Float parseVoltage(String resp) {
        String cleaned = resp.replaceAll("[^0-9.]", "");
        if (cleaned.isEmpty()) return null;
        try {
            return Float.parseFloat(cleaned);
        } catch (NumberFormatException e) {
            return null;
        }
    }
}
