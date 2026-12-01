
package com.pes.networktester;

import android.app.Activity;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.widget.*;

import java.net.*;
import java.nio.*;
import java.security.SecureRandom;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicBoolean;

public class MainActivity extends Activity {

    private static final int PORT = 18082;

    private DatagramSocket socket;

    private EditText peerInput;
    private TextView endpointView, statusView, statsView;

    private final Handler ui = new Handler(Looper.getMainLooper());

    private final AtomicBoolean running =
        new AtomicBoolean(false);

    private final AtomicBoolean discovering =
        new AtomicBoolean(false);

    private volatile String endpoint = "Not discovered";

    private volatile long sent = 0;
    private volatile long pongs = 0;
    private volatile long pingReceived = 0;
    private volatile long pongSent = 0;

    private volatile String lastPeer = "none";

    private volatile long lastRtt = -1;
    private volatile long previousRtt = -1;

    private volatile double jitter = 0;

    @Override
    public void onCreate(Bundle saved) {
        super.onCreate(saved);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(1);
        root.setPadding(24, 24, 24, 24);

        TextView title = new TextView(this);
        title.setText("PES Network Tester");
        title.setTextSize(25);
        root.addView(title);

        TextView info = new TextView(this);
        info.setText(
            "Test direct UDP communication between two phones. Both phones must run the test."
        );
        root.addView(info);

        endpointView = new TextView(this);
        endpointView.setText("Your endpoint: " + endpoint);
        root.addView(endpointView);

        Button discover = new Button(this);
        discover.setText("1. Discover UDP endpoint");
        root.addView(discover);
        discover.setOnClickListener(v -> discover());

        peerInput = new EditText(this);
        peerInput.setSingleLine(true);
        peerInput.setHint("Peer IPv4:port");
        root.addView(peerInput);

        Button start = new Button(this);
        start.setText("2. Start UDP test");
        root.addView(start);
        start.setOnClickListener(v -> startTest());

        Button stop = new Button(this);
        stop.setText("Stop test");
        root.addView(stop);
        stop.setOnClickListener(v -> stopTest());

        statusView = new TextView(this);
        statusView.setText("Status: waiting");
        root.addView(statusView);

        statsView = new TextView(this);
        root.addView(statsView);
        Button relayButton = new Button(this);
relayButton.setText("Open WebSocket Relay Test");
root.addView(relayButton);
relayButton.setOnClickListener(v ->
    startActivity(new android.content.Intent(this, RelayActivity.class))
);

        setContentView(root);

        openSocket();
        updateStats();
    }

    private synchronized void openSocket() {
        try {
            if (socket != null && !socket.isClosed()) {
                return;
            }

            socket = new DatagramSocket(null);
            socket.setReuseAddress(true);
            socket.bind(new InetSocketAddress(PORT));
            socket.setSoTimeout(1000);

        } catch (Exception e) {
            status("Socket error: " + e.getMessage());
        }
    }

    private void discover() {

        if (running.get()) {
            status("Stop UDP test before discovering endpoint.");
            return;
        }

        if (!discovering.compareAndSet(false, true)) {
            status("Endpoint discovery is already running.");
            return;
        }

        new Thread(() -> {
            try {
                openSocket();

                if (socket == null || socket.isClosed()) {
                    status("Socket is not available.");
                    return;
                }

                byte[] request = new byte[20];

                ByteBuffer b = ByteBuffer.wrap(request);
                b.order(ByteOrder.BIG_ENDIAN);

                b.putShort((short) 1);
                b.putShort((short) 0);
                b.putInt(0x2112A442);

                byte[] transaction = new byte[12];
                new SecureRandom().nextBytes(transaction);
                b.put(transaction);

                InetAddress server =
                    InetAddress.getByName("stun.l.google.com");

                socket.send(new DatagramPacket(
                    request,
                    request.length,
                    server,
                    19302
                ));

                byte[] data = new byte[512];

                DatagramPacket response =
                    new DatagramPacket(data, data.length);

                socket.setSoTimeout(5000);
                socket.receive(response);

                String result =
                    parseStun(data, response.getLength());

                endpoint = result;

                ui.post(() ->
                    endpointView.setText("Your endpoint: " + result)
                );

                status(
                    "STUN succeeded. Share your endpoint with the other phone."
                );

            } catch (Exception e) {
                status("STUN failed: " + e.getMessage());

            } finally {
                if (socket != null && !socket.isClosed()) {
                    try {
                        socket.setSoTimeout(1000);
                    } catch (Exception ignored) {
                    }
                }

                discovering.set(false);
            }

        }).start();
    }

    private String parseStun(byte[] data, int length)
            throws Exception {

        if (length < 20) {
            throw new Exception("Invalid STUN response");
        }

        ByteBuffer b = ByteBuffer.wrap(data)
            .order(ByteOrder.BIG_ENDIAN);

        b.position(20);

        while (b.position() + 4 <= length) {

            int type = b.getShort() & 0xffff;
            int size = b.getShort() & 0xffff;

            int start = b.position();

            if (start + size > length) {
                break;
            }

            if (type == 0x0020 || type == 0x0001) {

                if (size >= 8 &&
                    (data[start + 1] & 255) == 1) {

                    int port =
                        ((data[start + 2] & 255) << 8) |
                        (data[start + 3] & 255);

                    byte[] ip = new byte[4];

                    if (type == 0x0020) {

                        port ^= 0x2112;

                        byte[] mask = {
                            0x21, 0x12,
                            (byte) 0xA4, 0x42
                        };

                        for (int i = 0; i < 4; i++) {
                            ip[i] = (byte)
                                (data[start + 4 + i] ^ mask[i]);
                        }

                    } else {

                        for (int i = 0; i < 4; i++) {
                            ip[i] = data[start + 4 + i];
                        }
                    }

                    return InetAddress.getByAddress(ip)
                        .getHostAddress() + ":" + port;
                }
            }

            b.position(
                start + size + ((4 - size % 4) % 4)
            );
        }

        throw new Exception("No IPv4 mapped address found");
    }

    private void startTest() {

        if (running.get()) {
            status("UDP test is already running.");
            return;
        }

        if (discovering.get()) {
            status("Wait for endpoint discovery to finish.");
            return;
        }

        String value =
            peerInput.getText().toString().trim();

        int colon = value.lastIndexOf(':');

        if (colon <= 0) {
            status("Enter peer endpoint as IPv4:port");
            return;
        }

        final String host =
            value.substring(0, colon);

        final int port;

        try {
            port = Integer.parseInt(
                value.substring(colon + 1)
            );

            if (port < 1 || port > 65535) {
                throw new Exception();
            }

        } catch (Exception e) {
            status("Invalid port");
            return;
        }

        try {
            openSocket();

            if (socket == null || socket.isClosed()) {
                status("Socket is not available.");
                return;
            }

            socket.setSoTimeout(1000);

            final InetAddress address =
                InetAddress.getByName(host);

            sent = 0;
            pongs = 0;
            pingReceived = 0;
            pongSent = 0;

            lastPeer = "none";

            lastRtt = -1;
            previousRtt = -1;
            jitter = 0;

            running.set(true);

            new Thread(this::receiveLoop).start();

            new Thread(() -> {

                while (running.get()) {
                    try {

                        long now =
                            System.currentTimeMillis();

                        byte[] bytes =
                            ("PING|" + now).getBytes("UTF-8");

                        socket.send(new DatagramPacket(
                            bytes,
                            bytes.length,
                            address,
                            port
                        ));

                        sent++;

                        updateStats();

                        Thread.sleep(1000);

                    } catch (Exception e) {

                        if (running.get()) {
                            status(
                                "Send error: " + e.getMessage()
                            );
                        }
                    }
                }

            }).start();

            status(
                "UDP test running. Both phones should start."
            );

        } catch (Exception e) {

            running.set(false);

            status(
                "Start failed: " + e.getMessage()
            );
        }
    }

    private void receiveLoop() {

        byte[] buffer = new byte[512];

        while (running.get()) {
            try {

                DatagramPacket packet =
                    new DatagramPacket(
                        buffer,
                        buffer.length
                    );

                socket.receive(packet);

                lastPeer =
                    packet.getAddress().getHostAddress()
                    + ":" + packet.getPort();

                String msg = new String(
                    packet.getData(),
                    packet.getOffset(),
                    packet.getLength(),
                    "UTF-8"
                );

                if (msg.startsWith("PING|")) {

                    pingReceived++;

                    byte[] pong =
                        ("PONG|" + msg.substring(5))
                        .getBytes("UTF-8");

                    socket.send(new DatagramPacket(
                        pong,
                        pong.length,
                        packet.getAddress(),
                        packet.getPort()
                    ));

                    pongSent++;

                    updateStats();

                } else if (msg.startsWith("PONG|")) {

                    long stamp =
                        Long.parseLong(msg.substring(5));

                    long rtt =
                        System.currentTimeMillis() - stamp;

                    pongs++;

                    lastRtt = rtt;

                    if (previousRtt >= 0) {

                        jitter = jitter * 0.8 +
                            Math.abs(rtt - previousRtt) * 0.2;
                    }

                    previousRtt = rtt;

                    updateStats();
                }

            } catch (SocketTimeoutException ignored) {

            } catch (Exception e) {

                if (running.get()) {
                    status(
                        "Receive error: " + e.getMessage()
                    );
                }
            }
        }
    }

    private void updateStats() {

        long s = sent;
        long p = pongs;

        long received = pingReceived;
        long replied = pongSent;

        long loss = s == 0 ? 0 :
            Math.max(0, 100 - (p * 100 / s));

        String rtt =
            lastRtt < 0 ? "--" : lastRtt + " ms";

        double currentJitter = jitter;

        String peer = lastPeer;

        ui.post(() -> statsView.setText(
            String.format(
                Locale.US,

                "Sent: %d | PONG received: %d | Approx. loss: %d%%\n"
                + "PING received: %d | PONG sent: %d\n"
                + "RTT: %s | Jitter: %.1f ms\n"
                + "Last peer: %s",

                s,
                p,
                loss,
                received,
                replied,
                rtt,
                currentJitter,
                peer
            )
        ));
    }

    private void status(String message) {

        ui.post(() ->
            statusView.setText("Status: " + message)
        );
    }

    private void stopTest() {

        running.set(false);

        status("Test stopped");
    }

    @Override
    protected void onDestroy() {

        stopTest();

        if (socket != null) {
            socket.close();
        }

        super.onDestroy();
    }
}
