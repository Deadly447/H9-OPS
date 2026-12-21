package io.github.deadly447.h9prog.link;

import android.annotation.SuppressLint;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothGatt;
import android.bluetooth.BluetoothGattCallback;
import android.bluetooth.BluetoothGattCharacteristic;
import android.bluetooth.BluetoothGattDescriptor;
import android.bluetooth.BluetoothGattService;
import android.bluetooth.BluetoothProfile;
import android.content.Context;
import android.os.Build;

import java.io.IOException;
import java.util.Arrays;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;

import io.github.deadly447.h9prog.core.InputBuffer;
import io.github.deadly447.h9prog.core.Link;

/**
 * The TD-H9's Bluetooth LE programming channel: service AE30 (write AE01, notify AE02), which
 * P2.5 firmware routes to the radio's clone protocol. Also subscribes to the KISS service, for
 * P2.5's write unlock (H9PP + radio PIN).
 */
@SuppressLint("MissingPermission")   // the activity asks for BLUETOOTH_CONNECT first
public final class BleLink implements Link {
    public static final UUID SERVICE = uuid16(0xAE30), WRITE = uuid16(0xAE01), NOTIFY = uuid16(0xAE02);
    static final UUID CCCD = uuid16(0x2902);
    static final UUID KISS = UUID.fromString("00000001-ba2a-46c9-ae49-01b0961f68bb"),
            KISS_TX = UUID.fromString("00000002-ba2a-46c9-ae49-01b0961f68bb"),
            KISS_RX = UUID.fromString("00000003-ba2a-46c9-ae49-01b0961f68bb");

    private final InputBuffer buf = new InputBuffer();
    private final InputBuffer kissIn = new InputBuffer();
    private volatile BluetoothGattDescriptor kissCccd;
    private volatile BluetoothGattCharacteristic kissTx;
    private volatile CountDownLatch ready = new CountDownLatch(1);
    private final Semaphore writeDone = new Semaphore(0);
    private volatile BluetoothGatt gatt;
    private volatile BluetoothGattCharacteristic tx;
    private volatile String failure;
    private volatile int mtu = 23;
    private volatile boolean closed;
    /** The failure was a dropped or refused connection (worth one more try at connecting). */
    private volatile boolean retryable;

    static UUID uuid16(int u) {
        return UUID.fromString(String.format("0000%04x-0000-1000-8000-00805f9b34fb", u));
    }

    /** Connection details for an app's developer log (set before connecting). */
    public static volatile io.github.deadly447.h9prog.core.Trace trace = io.github.deadly447.h9prog.core.Trace.NONE;

    private static void note(String s) {
        io.github.deadly447.h9prog.core.Trace t = trace;
        if (t != null) t.note(s);
    }

    public BleLink(Context ctx, BluetoothDevice dev) throws IOException {
        // Two tries: a first connect often fails on Android (status 133) and works straight after.
        for (int attempt = 1; attempt <= 2; attempt++) {
            failure = null;
            retryable = false;
            buf.reset();
            kissIn.reset();
            ready = new CountDownLatch(1);
            note("Bluetooth: connecting, try " + attempt);
            gatt = dev.connectGatt(ctx, false, cb, BluetoothDevice.TRANSPORT_LE);
            try {
                if (!ready.await(15, TimeUnit.SECONDS)) failure = "The radio didn't answer over Bluetooth";
            } catch (InterruptedException e) {
                failure = "Interrupted";
                break;
            }
            if (failure == null || attempt == 2 || !retryable) break;
            BluetoothGatt g = gatt;
            g.disconnect();
            g.close();
            try { Thread.sleep(600); } catch (InterruptedException e) { break; }
        }
        if (failure == null && mtu < 40)
            failure = "The Bluetooth link is too small for programming (MTU " + mtu + "; needs 40)";
        if (failure != null) {
            note("Bluetooth: " + failure);
            close();
            throw new IOException(failure);
        }
        note("Bluetooth: ready, MTU " + mtu + (kissTx != null ? ", KISS service there (PIN unlock possible)" : ", no KISS service"));
    }

    private final BluetoothGattCallback cb = new BluetoothGattCallback() {
        @Override public void onConnectionStateChange(BluetoothGatt g, int status, int state) {
            note("Bluetooth: state " + state + ", status " + status);
            if (state == BluetoothProfile.STATE_CONNECTED) {
                g.requestConnectionPriority(BluetoothGatt.CONNECTION_PRIORITY_HIGH);
                // a whole 37-byte block in one packet; if Android refuses the request there is
                // no callback, so discover now (the MTU check then reports the small link)
                if (!g.requestMtu(247)) g.discoverServices();
            } else if (state == BluetoothProfile.STATE_DISCONNECTED) {
                if (failure == null && !closed) {
                    failure = "Bluetooth disconnected (radio off, out of range, or another phone?)";
                    retryable = ready.getCount() > 0;    // only while still connecting
                }
                ready.countDown();
                writeDone.release();                     // wakes a waiting write; send() checks failure
                buf.wake();                              // and a waiting read
            }
        }

        @Override public void onMtuChanged(BluetoothGatt g, int m, int status) {
            note("Bluetooth: MTU " + m + ", status " + status);
            if (status == BluetoothGatt.GATT_SUCCESS) mtu = m;
            g.discoverServices();
        }

        @Override public void onServicesDiscovered(BluetoothGatt g, int status) {
            BluetoothGattService s = g.getService(SERVICE);
            if (s == null || s.getCharacteristic(WRITE) == null || s.getCharacteristic(NOTIFY) == null) {
                failure = "This radio has no AE30 Bluetooth channel";
                ready.countDown();
                return;
            }
            tx = s.getCharacteristic(WRITE);
            BluetoothGattService k = g.getService(KISS);
            if (k != null && k.getCharacteristic(KISS_TX) != null && k.getCharacteristic(KISS_RX) != null) {
                kissTx = k.getCharacteristic(KISS_TX);
                BluetoothGattCharacteristic krx = k.getCharacteristic(KISS_RX);
                g.setCharacteristicNotification(krx, true);
                kissCccd = krx.getDescriptor(CCCD);   // written after AE02's (one GATT operation at a time)
            }
            BluetoothGattCharacteristic rx = s.getCharacteristic(NOTIFY);
            g.setCharacteristicNotification(rx, true);
            BluetoothGattDescriptor d = rx.getDescriptor(CCCD);
            if (d == null) { ready.countDown(); return; }
            enable(g, d);
        }

        @Override public void onDescriptorWrite(BluetoothGatt g, BluetoothGattDescriptor d, int status) {
            if (status != BluetoothGatt.GATT_SUCCESS) note("Bluetooth: subscription " + d.getCharacteristic().getUuid()
                    + " refused, status " + status);
            if (status != BluetoothGatt.GATT_SUCCESS && d != kissCccd) {
                failure = "The radio refused to send replies (notifications on AE02, status " + status + ")";
                ready.countDown();
                return;
            }
            BluetoothGattDescriptor next = kissCccd;
            if (next != null && d != next) {
                enable(g, next);
                return;
            }
            ready.countDown();
        }

        @Override public void onCharacteristicChanged(BluetoothGatt g, BluetoothGattCharacteristic c, byte[] v) {
            got(c.getUuid(), v);
        }

        @SuppressWarnings("deprecation")
        @Override public void onCharacteristicChanged(BluetoothGatt g, BluetoothGattCharacteristic c) {
            if (Build.VERSION.SDK_INT < 33) got(c.getUuid(), c.getValue());
        }

        @Override public void onCharacteristicWrite(BluetoothGatt g, BluetoothGattCharacteristic c, int status) {
            if (status != BluetoothGatt.GATT_SUCCESS) note("Bluetooth: write to " + c.getUuid() + " failed, status " + status);
            writeDone.release();
        }
    };

    private void got(UUID u, byte[] v) {
        if (v == null) return;
        if (NOTIFY.equals(u)) buf.add(v, 0, v.length);
        else if (KISS_RX.equals(u)) kissIn.add(v, 0, v.length);
    }

    @SuppressWarnings("deprecation")
    static void enable(BluetoothGatt g, BluetoothGattDescriptor d) {
        if (Build.VERSION.SDK_INT >= 33) {
            g.writeDescriptor(d, BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE);
        } else {
            d.setValue(BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE);
            g.writeDescriptor(d);
        }
    }

    /**
     * P2.5: unlocks writing the radio's memory with its PIN (KISS SetHardware "H9PP" + PIN).
     * Returns the radio's answer: 'U' unlocked, 'B' wrong PIN, 'X' too many tries, 0 no answer.
     */
    public char unlock(String pin) throws IOException {
        if (kissTx == null) throw new IOException("This radio has no KISS service (not P2 firmware?)");
        byte[] p = pin.getBytes(java.nio.charset.StandardCharsets.US_ASCII);
        byte[] f = new byte[7 + p.length];
        f[0] = (byte) 0xC0; f[1] = 0x06; f[2] = 'H'; f[3] = '9'; f[4] = 'P'; f[5] = 'P';
        System.arraycopy(p, 0, f, 6, p.length);
        f[f.length - 1] = (byte) 0xC0;
        kissIn.clear();
        send(kissTx, f, BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT);
        // The reply is queued for the radio's main loop: C0 06 'H' '9' 'P' 'R' <code> C0,
        // possibly among other KISS traffic. Look for it for up to 3 s.
        long end = System.currentTimeMillis() + 3000;
        StringBuilder seen = new StringBuilder();
        while (System.currentTimeMillis() < end) {
            if (failure != null) throw new IOException(failure);
            byte[] b = kissIn.read(64, 200);
            for (byte x : b) seen.append((char) (x & 0xFF));
            int i = seen.indexOf("H9PR");
            if (i >= 0 && seen.length() > i + 4) return seen.charAt(i + 4);
        }
        return 0;
    }

    @SuppressWarnings("deprecation")
    private void send(BluetoothGattCharacteristic c, byte[] part, int type) throws IOException {
        if (failure != null) throw new IOException(failure);
        writeDone.drainPermits();
        boolean ok;
        if (Build.VERSION.SDK_INT >= 33) {
            ok = gatt.writeCharacteristic(c, part, type) == BluetoothGatt.GATT_SUCCESS;
        } else {
            c.setWriteType(type);
            c.setValue(part);
            ok = gatt.writeCharacteristic(c);
        }
        if (!ok) throw new IOException(failure != null ? failure : "Bluetooth write failed");
        try {
            if (!writeDone.tryAcquire(2, TimeUnit.SECONDS)) throw new IOException("Bluetooth write timed out");
        } catch (InterruptedException e) {
            throw new java.io.InterruptedIOException();
        }
        if (failure != null) throw new IOException(failure);
    }

    @Override public void write(byte[] d) throws IOException {
        int chunk = Math.max(20, mtu - 3);   // a clone frame (37 bytes) must go in one write
        for (int off = 0; off < d.length; off += chunk) {
            if (failure != null) throw new IOException(failure);
            send(tx, Arrays.copyOfRange(d, off, Math.min(d.length, off + chunk)),
                    BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE);
        }
    }

    @Override public byte[] read(int n, int timeoutMs) throws IOException {
        if (failure != null) throw new IOException(failure);
        byte[] b = buf.read(n, timeoutMs);
        // a disconnect ends the wait early; a plain IOException isn't retried by Clone
        if (b.length < n && failure != null) throw new IOException(failure);
        return b;
    }

    @Override public void clearInput() { buf.clear(); }

    @Override public String kind() { return "Bluetooth"; }

    @Override public void close() {
        closed = true;
        BluetoothGatt g = gatt;
        if (g != null) {
            g.disconnect();
            g.close();
        }
    }
}
