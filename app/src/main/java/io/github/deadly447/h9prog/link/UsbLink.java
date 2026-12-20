package io.github.deadly447.h9prog.link;

import android.hardware.usb.UsbConstants;
import android.hardware.usb.UsbDevice;
import android.hardware.usb.UsbDeviceConnection;
import android.hardware.usb.UsbEndpoint;
import android.hardware.usb.UsbInterface;
import android.hardware.usb.UsbManager;

import java.io.IOException;

import io.github.deadly447.h9prog.core.InputBuffer;
import io.github.deadly447.h9prog.core.Link;

/**
 * The TD-H9's USB-C port in normal mode: a CDC-ACM serial port (Jieli 4c4a:4155), at 38400 baud
 * with DTR and RTS on, as CHIRP opens it. Plain Android USB host API, no driver library.
 */
public final class UsbLink implements Link {
    public static final int VID = 0x4C4A, PID = 0x4155;
    static final int BAUD = 38400;

    private final UsbDeviceConnection conn;
    private final UsbInterface ctrl, data;
    private final UsbEndpoint in, out;
    private final InputBuffer buf = new InputBuffer();
    private volatile boolean open = true;
    private volatile boolean gone;
    private final UsbManager um;
    private final String devName;
    private final Thread reader;

    /** The TD-H9 if one is plugged in, else another Jieli (VID 4c4a) serial device (a radio
     *  that reports another product ID), else null. Other USB devices are left alone. */
    public static UsbDevice find(UsbManager um) {
        UsbDevice any = null;
        for (UsbDevice d : um.getDeviceList().values()) {
            if (d.getVendorId() != VID) continue;
            if (d.getProductId() == PID) return d;
            for (int i = 0; i < d.getInterfaceCount(); i++)
                if (d.getInterface(i).getInterfaceClass() == UsbConstants.USB_CLASS_CDC_DATA) any = d;
        }
        return any;
    }

    public UsbLink(UsbManager um, UsbDevice dev) throws IOException {
        UsbInterface c = null, dt = null;
        UsbEndpoint i = null, o = null;
        for (int k = 0; k < dev.getInterfaceCount(); k++) {
            UsbInterface f = dev.getInterface(k);
            if (f.getInterfaceClass() == UsbConstants.USB_CLASS_COMM && c == null) c = f;
            UsbEndpoint fi = null, fo = null;
            for (int e = 0; e < f.getEndpointCount(); e++) {
                UsbEndpoint ep = f.getEndpoint(e);
                if (ep.getType() != UsbConstants.USB_ENDPOINT_XFER_BULK) continue;
                if (ep.getDirection() == UsbConstants.USB_DIR_IN) fi = ep; else fo = ep;
            }
            if (fi != null && fo != null && dt == null) { dt = f; i = fi; o = fo; }
        }
        if (dt == null) throw new IOException("The radio's USB serial port wasn't found");
        UsbDeviceConnection cn = um.openDevice(dev);
        if (cn == null) throw new IOException("USB permission was not given");
        if (c != null) cn.claimInterface(c, true);
        if (!cn.claimInterface(dt, true)) {
            cn.close();
            throw new IOException("Couldn't open the radio's USB port (in use by another app?)");
        }
        conn = cn; ctrl = c; data = dt; in = i; out = o;
        this.um = um;
        devName = dev.getDeviceName();
        int ifNum = c != null ? c.getId() : dt.getId();
        byte[] coding = {(byte) BAUD, (byte) (BAUD >> 8), (byte) (BAUD >> 16), (byte) (BAUD >> 24),
                0 /* 1 stop bit */, 0 /* no parity */, 8 /* data bits */};
        conn.controlTransfer(0x21, 0x20, 0, ifNum, coding, coding.length, 1000);   // SET_LINE_CODING
        conn.controlTransfer(0x21, 0x22, 0x03, ifNum, null, 0, 1000);              // DTR + RTS
        reader = new Thread(this::readLoop, "usb-reader");
        reader.setDaemon(true);
        reader.start();
    }

    private void readLoop() {
        byte[] b = new byte[Math.max(64, in.getMaxPacketSize())];
        int quickFails = 0;
        while (open) {
            long t0 = System.nanoTime();
            int n = conn.bulkTransfer(in, b, b.length, 100);
            if (n > 0) { buf.add(b, 0, n); quickFails = 0; continue; }
            // -1 after the full 100 ms is just "nothing came"; -1 at once, again and again, is
            // a port that's gone (cable out): stop, and wake a waiting read.
            if (n < 0 && System.nanoTime() - t0 < 10_000_000L && ++quickFails >= 5) {
                if (!um.getDeviceList().containsKey(devName)) {
                    gone = true;
                    buf.wake();
                    return;
                }
                quickFails = 0;
                try { Thread.sleep(20); } catch (InterruptedException e) { return; }
            }
        }
    }

    @Override public void write(byte[] d) throws IOException {
        int off = 0;
        while (off < d.length) {
            int n = conn.bulkTransfer(out, d, off, d.length - off, 1000);
            if (n <= 0) throw new IOException(gone || !um.getDeviceList().containsKey(devName)
                    ? "The USB cable was unplugged" : "USB write failed");
            off += n;
        }
    }

    @Override public byte[] read(int n, int timeoutMs) throws IOException {
        if (gone) throw new IOException("The USB cable was unplugged");
        byte[] b = buf.read(n, timeoutMs);
        if (b.length < n && gone) throw new IOException("The USB cable was unplugged");
        return b;
    }

    @Override public void clearInput() { buf.clear(); }

    @Override public String kind() { return "USB"; }

    @Override public void close() {
        open = false;
        try { reader.join(300); } catch (InterruptedException ignored) { }
        try { conn.releaseInterface(data); if (ctrl != null) conn.releaseInterface(ctrl); } catch (Exception ignored) { }
        conn.close();
    }
}
