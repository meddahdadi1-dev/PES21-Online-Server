
package com.pes.networktester;

import android.app.Activity;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.net.URLEncoder;
import java.util.Locale;

import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.WebSocket;
import okhttp3.WebSocketListener;

public class RelayActivity extends Activity {

    private final Handler handler = new Handler(Looper.getMainLooper());
    private OkHttpClient client;
    private WebSocket webSocket;

    private EditText gameInput, playerInput;
    private TextView statusView, statsView;

    private boolean running = false;
    private int sent = 0, pongReceived = 0;
    private int pingReceived = 0, pongSent = 0;
    private long lastRtt = -1;
    private long totalRtt = 0;

    private final Runnable pingTask = new Runnable() {
        @Override
        public void run() {
            if (!running || webSocket == null) return;

            long now = System.currentTimeMillis();
            if (webSocket.send("RELAY_PING|" + now)) {
                sent++;
                updateStats();
            }

            handler.postDelayed(this, 1000);
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(24, 24, 24, 24);

        gameInput = new EditText(this);
        gameInput.setSingleLine(true);
        gameInput.setText("relay-test-001");
        gameInput.setHint("game_id");
        root.addView(gameInput);

        playerInput = new EditText(this);
        playerInput.setSingleLine(true);
        playerInput.setHint("player_id: phone-a or phone-b");
        root.addView(playerInput);

        Button connectButton = new Button(this);
        connectButton.setText("CONNECT");
        root.addView(connectButton);
        connectButton.setOnClickListener(v -> connectRelay());

        Button startButton = new Button(this);
        startButton.setText("START RELAY TEST");
        root.addView(startButton);
        startButton.setOnClickListener(v -> startTest());

        Button stopButton = new Button(this);
        stopButton.setText("STOP RELAY TEST");
        root.addView(stopButton);
        stopButton.setOnClickListener(v -> stopTest());

        Button disconnectButton = new Button(this);
        disconnectButton.setText("DISCONNECT");
        root.addView(disconnectButton);
        disconnectButton.setOnClickListener(v -> disconnectRelay());

        statusView = new TextView(this);
        statusView.setText("Status: waiting");
        root.addView(statusView);

        statsView = new TextView(this);
        root.addView(statsView);

        setContentView(root);
        updateStats();
    }

    private void connectRelay() {
        String room = gameInput.getText().toString().trim();
        String player = playerInput.getText().toString().trim();

        if (room.isEmpty() || player.isEmpty()) {
            status("Enter game_id and player_id first");
            return;
        }

        if (webSocket != null) {
            status("Already connected or connecting. Disconnect first.");
            return;
        }

        try {
            String url = "wss://pes21-online-server.onrender.com/relay?game_id="
                    + URLEncoder.encode(room, "UTF-8")
                    + "&player_id=" + URLEncoder.encode(player, "UTF-8");

            client = new OkHttpClient();
            Request request = new Request.Builder().url(url).build();

            status("Connecting to relay...");

            webSocket = client.newWebSocket(request, new WebSocketListener() {
                @Override
                public void onOpen(WebSocket socket, Response response) {
                    runOnUiThread(() -> status("WebSocket connected. Waiting for peer..."));
                }

                @Override
                public void onMessage(WebSocket socket, String message) {
                    if (message.startsWith("RELAY_PING|")) {
                        String timestamp = message.substring("RELAY_PING|".length());

                        runOnUiThread(() -> {
                            pingReceived++;
                            if (socket.send("RELAY_PONG|" + timestamp)) {
                                pongSent++;
                            }
                            updateStats();
                        });
                        return;
                    }

                    if (message.startsWith("RELAY_PONG|")) {
                        try {
                            long timestamp = Long.parseLong(
                                    message.substring("RELAY_PONG|".length())
                            );
                            long rtt = System.currentTimeMillis() - timestamp;

                            runOnUiThread(() -> {
                                pongReceived++;
                                lastRtt = rtt;
                                totalRtt += rtt;
                                updateStats();
                            });
                        } catch (NumberFormatException ignored) {
                        }
                        return;
                    }

                    runOnUiThread(() -> {
                        if (message.contains("PEER_CONNECTED")) {
                            status("Peer connected. Ready to test.");
                        } else if (message.contains("RELAY_READY")) {
                            status("Relay ready. Waiting for peer...");
                        } else if (message.contains("PEER_DISCONNECTED")) {
                            status("Peer disconnected.");
                        } else {
                            status("Relay: " + message);
                        }
                    });
                }

                @Override
                public void onFailure(WebSocket socket, Throwable error, Response response) {
                    runOnUiThread(() -> {
                        running = false;
                        handler.removeCallbacks(pingTask);
                        webSocket = null;
                        status("Connection failed: " + error.getMessage());
                    });
                }

                @Override
                public void onClosed(WebSocket socket, int code, String reason) {
                    runOnUiThread(() -> {
                        running = false;
                        handler.removeCallbacks(pingTask);
                        webSocket = null;
                        status("Disconnected: " + reason);
                    });
                }
            });

        } catch (Exception e) {
            webSocket = null;
            status("Error: " + e.getMessage());
        }
    }

    private void startTest() {
        if (webSocket == null) {
            status("Connect first");
            return;
        }

        if (running) return;

        running = true;
        sent = 0;
        pongReceived = 0;
        pingReceived = 0;
        pongSent = 0;
        lastRtt = -1;
        totalRtt = 0;

        status("Relay test running...");
        handler.post(pingTask);
        updateStats();
    }

    private void stopTest() {
        running = false;
        handler.removeCallbacks(pingTask);
        status("Relay test stopped");
        updateStats();
    }

    private void disconnectRelay() {
        stopTest();

        if (webSocket != null) {
            webSocket.close(1000, "User disconnected");
            webSocket = null;
        }

        status("Disconnected");
    }

    private void updateStats() {
        int loss = sent == 0 ? 0 :
                Math.max(0, (sent - pongReceived) * 100 / sent);

        String rttText = lastRtt < 0 ? "--" :
                String.format(Locale.US, "%d ms", lastRtt);

        statsView.setText(
                "Sent: " + sent
                        + " | PONG received: " + pongReceived
                        + " | Approx. loss: " + loss + "%\n"
                        + "PING received: " + pingReceived
                        + " | PONG sent: " + pongSent + "\n"
                        + "Last RTT: " + rttText
        );
    }

    private void status(String message) {
        statusView.setText("Status: " + message);
    }

    @Override
    protected void onDestroy() {
        stopTest();

        if (webSocket != null) {
            webSocket.close(1000, "Activity closed");
            webSocket = null;
        }

        if (client != null) {
            client.dispatcher().cancelAll();
            client.connectionPool().evictAll();
            client = null;
        }

        super.onDestroy();
    }
}
