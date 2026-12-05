
const express = require("express");
const { randomUUID } = require("crypto");

const router = express.Router();

const waitingPlayers = new Map();
const playerMatches = new Map();

function getMatchResponse(match, playerId) {
  const isHome = match.home.player_id === playerId;

  return {
    status: "MATCH_FOUND",
    game_id: match.game_id,
    side: isHome ? "HOME" : "AWAY",
    opponent: isHome ? match.away : match.home,
    self: isHome ? match.home : match.away
  };
}

router.post("/join", (req, res) => {
  console.log("[PES21] JOIN RECEIVED:", {
    body: req.body,
    ip: req.ip,
    time: new Date().toISOString()
  });

  const {
    player_id,
    player_name,
    team_name,
    team_id,
    rating,
    lan_ip,
    udp_port
  } = req.body || {};

  if (player_id === undefined || player_id === null ||
      String(player_id).trim() === "") {
    return res.status(400).json({
      error: "player_id is required"
    });
  }

  const id = String(player_id).trim();

  if (playerMatches.has(id)) {
    return res.json(getMatchResponse(playerMatches.get(id), id));
  }

  const forwarded = req.headers["x-forwarded-for"];
const wanIp = String(forwarded || req.ip || "")
  .split(",")[0]
  .trim();

const player = {
  player_id: id,
  user_id: Number(id),
  player_name: String(player_name || "Player"),
  user_name: String(player_name || "Player"),
  team_name: String(team_name || ""),
  team_id: Number(team_id) || 0,
  base_team_id: Number(team_id) || 0,
  rating: Number(rating) || 0,
  lan_ip: String(lan_ip || ""),
  wan_ip: wanIp,
  udp_port: Number(udp_port) || 0,
  port: Number(udp_port) || 0
};

  if (waitingPlayers.has(id)) {
    waitingPlayers.set(id, player);
    return res.json({ status: "SEARCHING" });
  }

  const opponent = [...waitingPlayers.values()]
    .find(p => p.player_id !== id);

  if (!opponent) {
    waitingPlayers.set(id, player);
    return res.json({ status: "SEARCHING" });
  }

  waitingPlayers.delete(opponent.player_id);

  const match = {
    game_id: randomUUID(),
    home: opponent,
    away: player
  };

  playerMatches.set(opponent.player_id, match);
  playerMatches.set(id, match);

  return res.json(getMatchResponse(match, id));
});

router.get("/status", (req, res) => {
  const id = String(req.query.player_id || "").trim();

  if (!id) {
    return res.status(400).json({
      error: "player_id is required"
    });
  }

  const match = playerMatches.get(id);

  if (match) {
    return res.json(getMatchResponse(match, id));
  }

  if (waitingPlayers.has(id)) {
    return res.json({ status: "SEARCHING" });
  }

  return res.json({ status: "IDLE" });
});

router.post(["/cancel", "/leave"], (req, res) => {
  const id = String(req.body?.player_id || "").trim();

  if (!id) {
    return res.status(400).json({
      error: "player_id is required"
    });
  }

  if (playerMatches.has(id)) {
    return res.json({ status: "MATCH_FOUND" });
  }

  waitingPlayers.delete(id);

  return res.json({ status: "CANCELLED" });
});

module.exports = router;
