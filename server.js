
const express = require("express");
const { createServer } = require("http");
const { WebSocketServer, WebSocket } = require("ws");
const matchmakingRouter = require("./routes/matchmaking");

const app = express();

app.use((req, res, next) => {
  res.setHeader("Access-Control-Allow-Origin", "*");
  res.setHeader("Access-Control-Allow-Methods", "GET, POST, OPTIONS");
  res.setHeader("Access-Control-Allow-Headers", "Content-Type");

  if (req.method === "OPTIONS") {
    return res.sendStatus(204);
  }

  next();
});

app.use(express.json());

app.get("/", (req, res) => {
  res.json({
    name: "PES21 Online Server",
    status: "running",
    version: "1.1.0",
    relay: "websocket-test"
  });
});

app.get("/health", (req, res) => {
  res.status(200).json({
    success: true,
    message: "PES21 server is healthy",
    relay: "websocket-test"
  });
});

app.use("/api/queue", matchmakingRouter);

const server = createServer(app);
const wss = new WebSocketServer({
  noServer: true,
  maxPayload: 64 * 1024
});

const relayRooms = new Map();

server.on("upgrade", (request, socket, head) => {
  let url;

  try {
    url = new URL(request.url, "http://localhost");
  } catch {
    socket.destroy();
    return;
  }

  if (url.pathname !== "/relay") {
    socket.destroy();
    return;
  }

  const gameId = (url.searchParams.get("game_id") || "").trim();
  const playerId = (url.searchParams.get("player_id") || "").trim();

  if (!gameId || !playerId || gameId.length > 128 || playerId.length > 128) {
    socket.write("HTTP/1.1 400 Bad Request\r\n\r\n");
    socket.destroy();
    return;
  }

  wss.handleUpgrade(request, socket, head, (ws) => {
    ws.gameId = gameId;
    ws.playerId = playerId;
    wss.emit("connection", ws, request);
  });
});

wss.on("connection", (ws) => {
  let room = relayRooms.get(ws.gameId);

  if (!room) {
    room = new Map();
    relayRooms.set(ws.gameId, room);
  }

  if (room.has(ws.playerId) || room.size >= 2) {
    ws.close(1008, "Room full or player already connected");
    return;
  }

  room.set(ws.playerId, ws);

  ws.send(JSON.stringify({
    type: "RELAY_READY",
    game_id: ws.gameId,
    players_connected: room.size
  }));

  for (const [otherId, peer] of room) {
    if (otherId !== ws.playerId && peer.readyState === WebSocket.OPEN) {
      peer.send(JSON.stringify({
        type: "PEER_CONNECTED",
        game_id: ws.gameId,
        players_connected: room.size
      }));
    }
  }

  ws.on("message", (data, isBinary) => {
    const currentRoom = relayRooms.get(ws.gameId);
    if (!currentRoom) return;

    for (const [otherId, peer] of currentRoom) {
      if (otherId !== ws.playerId && peer.readyState === WebSocket.OPEN) {
        peer.send(data, { binary: isBinary });
      }
    }
  });

  ws.on("close", () => {
    const currentRoom = relayRooms.get(ws.gameId);
    if (!currentRoom) return;

    currentRoom.delete(ws.playerId);

    for (const peer of currentRoom.values()) {
      if (peer.readyState === WebSocket.OPEN) {
        peer.send(JSON.stringify({
          type: "PEER_DISCONNECTED",
          game_id: ws.gameId
        }));
      }
    }

    if (currentRoom.size === 0) {
      relayRooms.delete(ws.gameId);
    }
  });
});

const PORT = process.env.PORT || 3000;

server.listen(PORT, "0.0.0.0", () => {
  console.log(`PES21 server running on port ${PORT}`);
});



