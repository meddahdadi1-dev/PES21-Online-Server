
const express = require("express");
const matchmakingRouter = require("./routes/matchmaking");

const app = express();

app.use(express.json());

app.get("/", (req, res) => {
  res.json({
    name: "PES21 Online Server",
    status: "running",
    version: "1.0.0"
  });
});

app.get("/health", (req, res) => {
  res.status(200).json({
    success: true,
    message: "PES21 server is healthy"
  });
});

app.use("/api/queue", matchmakingRouter);

const PORT = process.env.PORT || 3000;

app.listen(PORT, "0.0.0.0", () => {
  console.log(`PES21 server running on port ${PORT}`);
});

