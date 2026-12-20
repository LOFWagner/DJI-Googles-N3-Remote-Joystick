package com.n3joystick;

import android.hardware.usb.UsbConstants;
import android.hardware.usb.UsbDevice;
import android.hardware.usb.UsbDeviceConnection;
import android.hardware.usb.UsbEndpoint;
import android.hardware.usb.UsbInterface;
import android.hardware.usb.UsbManager;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;

/**
 * Pure-Java USB Host ADB client for DJI Goggles N3.
 * Speaks ADB protocol 0x01000001 with shell_v2 raw framing (`shell,v2,raw:sh`),
 * matching desktop `adb.exe shell sh`.
 */
public final class AdbUsbClient {

    public interface Listener {
        void onStateChanged(boolean connected, String message);
        void onLog(String line);
    }

    private static final int A_CNXN = 0x4E584E43;
    private static final int A_AUTH = 0x48545541;
    private static final int A_OPEN = 0x4E45504F;
    private static final int A_OKAY = 0x59414B4F;
    private static final int A_CLSE = 0x45534C43;
    private static final int A_WRTE = 0x45545257;

    private static final int ADB_VERSION = 0x01000001;
    private static final int MAX_DATA = 4096;
    private static final int LOCAL_ID = 1;

    // shell_v2 packet IDs
    private static final byte ID_STDIN  = 0;
    private static final byte ID_STDOUT = 1;
    private static final byte ID_STDERR = 2;
    private static final byte ID_EXIT   = 3;

    private final Listener listener;
    private final Object txLock = new Object();
    private final BlockingQueue<String> cmdQueue = new LinkedBlockingQueue<>();
    private final Semaphore writeReady = new Semaphore(0);

    private volatile boolean running = false;
    private volatile boolean connected = false;
    private volatile int remoteId = 0;
    private volatile int remoteMaxData = MAX_DATA;

    private UsbDeviceConnection conn;
    private UsbInterface adbIface;
    private UsbEndpoint epIn;
    private UsbEndpoint epOut;
    private Thread readerThread;
    private Thread writerThread;

    public AdbUsbClient(Listener listener) {
        this.listener = listener;
    }

    public static UsbInterface findAdbInterface(UsbDevice device) {
        for (int i = 0; i < device.getInterfaceCount(); i++) {
            UsbInterface iface = device.getInterface(i);
            if (iface.getInterfaceClass() == 0xFF
                    && iface.getInterfaceSubclass() == 0x42
                    && iface.getInterfaceProtocol() == 0x01) {
                return iface;
            }
        }
        return null;
    }

    public boolean isConnected() {
        return connected;
    }

    public boolean isConnectingOrConnected() {
        return running || connected;
    }

    public synchronized void connect(UsbManager usbManager, UsbDevice device) {
        disconnect();

        UsbInterface iface = findAdbInterface(device);
        if (iface == null) {
            notifyState(false, "ADB interface not found (wait ~8s after goggles boot)");
            return;
        }

        UsbEndpoint inEp = null;
        UsbEndpoint outEp = null;
        for (int i = 0; i < iface.getEndpointCount(); i++) {
            UsbEndpoint ep = iface.getEndpoint(i);
            if (ep.getType() == UsbConstants.USB_ENDPOINT_XFER_BULK) {
                if (ep.getDirection() == UsbConstants.USB_DIR_IN) {
                    inEp = ep;
                } else {
                    outEp = ep;
                }
            }
        }
        if (inEp == null || outEp == null) {
            notifyState(false, "ADB bulk endpoints missing");
            return;
        }

        UsbDeviceConnection connection = usbManager.openDevice(device);
        if (connection == null) {
            notifyState(false, "Failed to open USB device");
            return;
        }
        if (!connection.claimInterface(iface, true)) {
            connection.close();
            notifyState(false, "Failed to claim ADB interface");
            return;
        }

        this.conn = connection;
        this.adbIface = iface;
        this.epIn = inEp;
        this.epOut = outEp;
        this.running = true;
        this.connected = false;
        this.remoteId = 0;
        this.remoteMaxData = MAX_DATA;
        this.cmdQueue.clear();
        this.writeReady.drainPermits();

        notifyState(false, "Connecting to N3 ADB...");
        log("USB opened: epIn=0x" + Integer.toHexString(inEp.getAddress())
                + " epOut=0x" + Integer.toHexString(outEp.getAddress())
                + " maxPktOut=" + outEp.getMaxPacketSize());

        readerThread = new Thread(this::ioLoop, "adb-reader");
        readerThread.setDaemon(true);
        readerThread.start();
    }

    public void sendShell(String command) {
        if (!connected) {
            return;
        }
        if (cmdQueue.size() > 32) {
            cmdQueue.poll();
        }
        cmdQueue.offer(command + "\n");
    }

    public synchronized void disconnect() {
        running = false;
        connected = false;
        cmdQueue.clear();
        writeReady.release(4);

        if (writerThread != null) {
            writerThread.interrupt();
            writerThread = null;
        }
        if (readerThread != null) {
            readerThread.interrupt();
            readerThread = null;
        }
        if (conn != null) {
            try {
                if (adbIface != null) {
                    conn.releaseInterface(adbIface);
                }
            } catch (Exception ignored) {
            }
            try {
                conn.close();
            } catch (Exception ignored) {
            }
            conn = null;
        }
        adbIface = null;
        epIn = null;
        epOut = null;
    }

    private void ioLoop() {
        try {
            // Match desktop adb.exe CNXN banner & version
            log("TX CNXN v2");
            sendPacket(A_CNXN, ADB_VERSION, MAX_DATA,
                    "host::features=shell_v2,cmd,stat_v2\0".getBytes(StandardCharsets.UTF_8));

            boolean shellOpened = false;
            while (running) {
                AdbPacket pkt = readPacket(1500);
                if (pkt == null) {
                    if (!running) break;
                    continue;
                }

                if (pkt.cmd == A_CNXN) {
                    String banner = pkt.data != null ? new String(pkt.data, StandardCharsets.UTF_8).trim() : "";
                    if (pkt.arg1 > 0 && pkt.arg1 < remoteMaxData) {
                        remoteMaxData = pkt.arg1;
                    }
                    log("RX CNXN ver=0x" + Integer.toHexString(pkt.arg0) + " max=" + pkt.arg1 + " " + banner);
                    if (!shellOpened) {
                        shellOpened = true;
                        log("TX OPEN shell,v2,raw:sh");
                        sendPacket(A_OPEN, LOCAL_ID, 0, "shell,v2,raw:sh\0".getBytes(StandardCharsets.UTF_8));
                    }
                } else if (pkt.cmd == A_AUTH) {
                    log("RX AUTH type=" + pkt.arg0);
                    notifyState(false, "Goggles requested ADB AUTH");
                    break;
                } else if (pkt.cmd == A_OKAY) {
                    log("RX OKAY arg0=" + pkt.arg0 + " arg1=" + pkt.arg1);
                    if (!connected && pkt.arg1 == LOCAL_ID) {
                        remoteId = pkt.arg0;
                        connected = true;
                        writeReady.release();
                        startWriterThread();
                        notifyState(true, "Connected to DJI Goggles N3");
                        sendShell("id; ls -la /dev/input/");
                    } else if (connected && pkt.arg1 == LOCAL_ID) {
                        writeReady.release();
                    }
                } else if (pkt.cmd == A_WRTE) {
                    if (pkt.arg1 == LOCAL_ID) {
                        sendPacket(A_OKAY, LOCAL_ID, pkt.arg0, null);
                        if (pkt.data != null && pkt.data.length > 0) {
                            decodeShellV2Output(pkt.data);
                        }
                    }
                } else if (pkt.cmd == A_CLSE) {
                    log("RX CLSE arg0=" + pkt.arg0 + " arg1=" + pkt.arg1);
                    notifyState(false, "ADB shell closed");
                    break;
                } else {
                    log("RX cmd=0x" + Integer.toHexString(pkt.cmd) + " len=" + (pkt.data != null ? pkt.data.length : 0));
                }
            }
        } catch (Exception e) {
            log("ERR ioLoop: " + e.getClass().getSimpleName() + ": " + e.getMessage());
            if (running) {
                notifyState(false, "Disconnected: " + e.getMessage());
            }
        } finally {
            connected = false;
            running = false;
            writeReady.release(4);
        }
    }

    private void decodeShellV2Output(byte[] raw) {
        int off = 0;
        while (off + 5 <= raw.length) {
            byte id = raw[off];
            int len = ByteBuffer.wrap(raw, off + 1, 4).order(ByteOrder.LITTLE_ENDIAN).getInt();
            off += 5;
            if (len < 0 || off + len > raw.length) {
                // Fallback: log remaining raw text
                String rem = new String(raw, Math.max(0, off - 5), raw.length - Math.max(0, off - 5), StandardCharsets.UTF_8)
                        .replace('\r', ' ').replace('\n', ' ').trim();
                if (!rem.isEmpty()) log("RAW: " + rem);
                return;
            }
            if (id == ID_STDOUT || id == ID_STDERR) {
                String txt = new String(raw, off, len, StandardCharsets.UTF_8)
                        .replace('\r', ' ').replace('\n', ' ').trim();
                if (!txt.isEmpty()) {
                    log((id == ID_STDOUT ? "OUT: " : "ERR: ") + txt);
                }
            } else if (id == ID_EXIT && len >= 1) {
                log("EXIT: " + (raw[off] & 0xFF));
            }
            off += len;
        }
    }

    private void startWriterThread() {
        writerThread = new Thread(() -> {
            while (running && connected) {
                try {
                    String cmd = cmdQueue.take();
                    boolean gotPermit = writeReady.tryAcquire(350, TimeUnit.MILLISECONDS);
                    if (!running || !connected) break;
                    byte[] payload = cmd.getBytes(StandardCharsets.UTF_8);
                    // Wrap in 5-byte shell_v2 STDIN frame
                    ByteBuffer frame = ByteBuffer.allocate(5 + payload.length).order(ByteOrder.LITTLE_ENDIAN);
                    frame.put(ID_STDIN);
                    frame.putInt(payload.length);
                    frame.put(payload);
                    byte[] framed = frame.array();
                    log("TX STDIN (" + payload.length + "B, ack=" + gotPermit + "): " + cmd.trim());
                    sendPacket(A_WRTE, LOCAL_ID, remoteId, framed);
                } catch (InterruptedException e) {
                    break;
                } catch (Exception e) {
                    log("ERR writer: " + e.getClass().getSimpleName() + ": " + e.getMessage());
                    if (running) {
                        notifyState(false, "Send error: " + e.getMessage());
                    }
                    break;
                }
            }
        }, "adb-writer");
        writerThread.setDaemon(true);
        writerThread.start();
    }

    private void sendPacket(int cmd, int arg0, int arg1, byte[] data) throws Exception {
        int len = (data == null) ? 0 : data.length;
        int crc = 0;
        if (data != null) {
            for (byte b : data) {
                crc += (b & 0xFF);
            }
        }
        ByteBuffer hdr = ByteBuffer.allocate(24).order(ByteOrder.LITTLE_ENDIAN);
        hdr.putInt(cmd);
        hdr.putInt(arg0);
        hdr.putInt(arg1);
        hdr.putInt(len);
        hdr.putInt(crc);
        hdr.putInt(cmd ^ 0xFFFFFFFF);
        byte[] hdrBytes = hdr.array();

        synchronized (txLock) {
            UsbDeviceConnection c = this.conn;
            UsbEndpoint out = this.epOut;
            if (c == null || out == null) {
                throw new IllegalStateException("USB closed");
            }
            int w = c.bulkTransfer(out, hdrBytes, hdrBytes.length, 1000);
            if (w != 24) {
                throw new IllegalStateException("USB header write failed (" + w + ")");
            }
            if (len > 0) {
                int offset = 0;
                while (offset < len) {
                    int chunk = Math.min(len - offset, remoteMaxData);
                    byte[] slice;
                    if (offset == 0 && chunk == len) {
                        slice = data;
                    } else {
                        slice = new byte[chunk];
                        System.arraycopy(data, offset, slice, 0, chunk);
                    }
                    int dw = c.bulkTransfer(out, slice, chunk, 1000);
                    if (dw < 0) {
                        throw new IllegalStateException("USB data write failed (" + dw + ")");
                    }
                    offset += dw;
                }
                if ((len % out.getMaxPacketSize()) == 0) {
                    c.bulkTransfer(out, new byte[0], 0, 500);
                }
            }
        }
    }

    private AdbPacket readPacket(int timeoutMs) throws Exception {
        UsbDeviceConnection c = this.conn;
        UsbEndpoint in = this.epIn;
        if (c == null || in == null) {
            throw new IllegalStateException("USB closed");
        }
        byte[] hdr = new byte[24];
        int r = c.bulkTransfer(in, hdr, 24, timeoutMs);
        if (r < 0) {
            return null;
        }
        if (r != 24) {
            throw new IllegalStateException("Short ADB header (" + r + ")");
        }
        ByteBuffer bb = ByteBuffer.wrap(hdr).order(ByteOrder.LITTLE_ENDIAN);
        int cmd = bb.getInt();
        int arg0 = bb.getInt();
        int arg1 = bb.getInt();
        int len = bb.getInt();
        bb.getInt(); // crc
        int magic = bb.getInt();
        if (magic != (cmd ^ 0xFFFFFFFF)) {
            throw new IllegalStateException("Invalid ADB magic");
        }

        byte[] payload = new byte[Math.max(0, len)];
        int got = 0;
        while (got < len) {
            byte[] buf = new byte[Math.min(len - got, MAX_DATA)];
            int dr = c.bulkTransfer(in, buf, buf.length, 1000);
            if (dr < 0) {
                throw new IllegalStateException("USB data read failed");
            }
            System.arraycopy(buf, 0, payload, got, dr);
            got += dr;
        }
        return new AdbPacket(cmd, arg0, arg1, payload);
    }

    private void notifyState(boolean isConn, String msg) {
        if (listener != null) {
            listener.onStateChanged(isConn, msg);
        }
    }

    private void log(String line) {
        if (listener != null) {
            listener.onLog(line);
        }
    }

    private static final class AdbPacket {
        final int cmd, arg0, arg1;
        final byte[] data;
        AdbPacket(int cmd, int arg0, int arg1, byte[] data) {
            this.cmd = cmd;
            this.arg0 = arg0;
            this.arg1 = arg1;
            this.data = data;
        }
    }
}
