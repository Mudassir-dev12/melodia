#!/usr/bin/env node
/**
 * Melodia Web + Download Analytics Server (Zero external dependencies)
 *
 * Serves:
 *   GET  /                    -> index.html (logs page visit server-side)
 *   GET  /downloads/<file>    -> APKs from ./downloads/ (logs download + supports Range requests)
 *   POST /api/track           -> optional client telemetry (screen, timezone, language, download click)
 *   GET  /admin               -> password-protected analytics dashboard
 *   GET  /api/admin/stats     -> JSON analytics for /admin
 *   POST /api/admin/clear     -> clear stored analytics logs
 *
 * Environment variables:
 *   PORT       (default: 3000)
 *   ADMIN_PASS (default: melodia-admin-change-me)
 */

const http = require("http");
const fs = require("fs");
const path = require("path");
const crypto = require("crypto");

const PORT = Number(process.env.PORT || 3000);
const ADMIN_PASS = process.env.ADMIN_PASS || "melodia-admin-change-me";
const WEB_DIR = __dirname;
const DOWNLOADS_DIR = path.join(WEB_DIR, "downloads");
const DATA_FILE = path.join(WEB_DIR, "analytics-logs.jsonl");
const MAX_RETURNED_EVENTS = 1000;

if (!process.env.ADMIN_PASS) {
  console.warn("[melodia-web] WARNING: Using default ADMIN_PASS. Set ADMIN_PASS env var in production!");
}

function getClientIp(req) {
  const cf = req.headers["cf-connecting-ip"];
  if (cf) return String(cf).split(",")[0].trim();
  const xff = req.headers["x-forwarded-for"];
  if (xff) return String(xff).split(",")[0].trim();
  const xReal = req.headers["x-real-ip"];
  if (xReal) return String(xReal).trim();
  return (req.socket && req.socket.remoteAddress ? req.socket.remoteAddress : "unknown").replace(/^::ffff:/, "");
}

function parseUserAgent(ua = "") {
  let os = "Other";
  let uaModel = "";
  if (/Android/i.test(ua)) {
    const m = ua.match(/Android\s([\d.]+)/i);
    os = m ? `Android ${m[1]}` : "Android";
    const mm = ua.match(/Android\s[\d.]+;\s*([^;)]+?)(?:\sBuild\/|;|\))/i);
    if (mm && mm[1] && mm[1].trim() !== "K") {
      uaModel = mm[1].trim();
    }
  } else if (/iPhone/i.test(ua)) {
    os = "iOS";
    uaModel = "iPhone";
  } else if (/iPad/i.test(ua)) {
    os = "iPadOS";
    uaModel = "iPad";
  } else if (/Windows NT 10\.0/i.test(ua)) {
    os = "Windows 10/11";
  } else if (/Windows/i.test(ua)) {
    os = "Windows";
  } else if (/Mac OS X/i.test(ua)) {
    os = "macOS";
  } else if (/Linux/i.test(ua)) {
    os = "Linux";
  }

  let browser = "Other";
  if (/Edg\//i.test(ua)) browser = "Edge";
  else if (/OPR\/|Opera/i.test(ua)) browser = "Opera";
  else if (/Chrome\//i.test(ua)) browser = "Chrome";
  else if (/Firefox\//i.test(ua)) browser = "Firefox";
  else if (/Safari\//i.test(ua)) browser = "Safari";
  else if (/curl|wget|python|okhttp/i.test(ua)) browser = "CLI/Bot";

  const device = /Mobile|Android|iPhone/i.test(ua) ? "Mobile" : /iPad|Tablet/i.test(ua) ? "Tablet" : "Desktop";
  return { os, browser, device, uaModel };
}

function appendEvent(entry) {
  try {
    fs.appendFile(DATA_FILE, JSON.stringify(entry) + "\n", "utf8", () => {});
  } catch (err) {
    console.error("Failed to write analytics:", err);
  }
}

function readAllEvents() {
  if (!fs.existsSync(DATA_FILE)) return [];
  try {
    const raw = fs.readFileSync(DATA_FILE, "utf8");
    const lines = raw.split("\n").filter(Boolean);
    const parsed = [];
    for (const line of lines) {
      try {
        parsed.push(JSON.parse(line));
      } catch (_) {}
    }
    return parsed;
  } catch (_) {
    return [];
  }
}

function checkAdminAuth(req) {
  const auth = req.headers["authorization"] || "";
  if (auth.startsWith("Basic ")) {
    const decoded = Buffer.from(auth.slice(6), "base64").toString("utf8");
    const idx = decoded.indexOf(":");
    const pass = idx >= 0 ? decoded.slice(idx + 1) : decoded;
    if (safeEqual(pass, ADMIN_PASS)) return true;
  }
  const cookie = req.headers["cookie"] || "";
  const match = cookie.match(/melodia_admin=([^;]+)/);
  if (match && safeEqual(decodeURIComponent(match[1]), expectedToken())) return true;
  return false;
}

function expectedToken() {
  return crypto.createHmac("sha256", ADMIN_PASS).update("melodia-admin-session").digest("hex");
}

function safeEqual(a, b) {
  const bufA = Buffer.from(String(a));
  const bufB = Buffer.from(String(b));
  if (bufA.length !== bufB.length) return false;
  return crypto.timingSafeEqual(bufA, bufB);
}

function sendJson(res, status, data) {
  const body = JSON.stringify(data);
  res.writeHead(status, {
    "Content-Type": "application/json; charset=utf-8",
    "Cache-Control": "no-store",
  });
  res.end(body);
}

function collectBody(req, maxBytes = 16384) {
  return new Promise((resolve) => {
    let total = 0;
    const chunks = [];
    req.on("data", (chunk) => {
      total += chunk.length;
      if (total <= maxBytes) chunks.push(chunk);
    });
    req.on("end", () => resolve(Buffer.concat(chunks).toString("utf8")));
    req.on("error", () => resolve(""));
  });
}

function serveApk(req, res, fileName) {
  const safeName = path.basename(fileName);
  const filePath = path.join(DOWNLOADS_DIR, safeName);
  if (!safeName.endsWith(".apk") || !fs.existsSync(filePath)) {
    res.writeHead(404, { "Content-Type": "text/plain; charset=utf-8" });
    res.end("APK not found");
    return;
  }

  const stat = fs.statSync(filePath);
  const ua = req.headers["user-agent"] || "";
  const parsed = parseUserAgent(ua);
  const range = req.headers["range"];

  // Log initial request or non-continuation range (bytes=0-...)
  if (!range || range.startsWith("bytes=0-")) {
    appendEvent({
      ts: new Date().toISOString(),
      type: "DOWNLOAD",
      target: safeName,
      edition: safeName.includes("-lite-") ? "Melodia Lite" : "Melodia",
      ip: getClientIp(req),
      model: String(req.headers["sec-ch-ua-model"] || parsed.uaModel || "").replace(/"/g, "").slice(0, 64),
      ua,
      os: parsed.os,
      browser: parsed.browser,
      device: parsed.device,
      lang: (req.headers["accept-language"] || "").split(",")[0].trim(),
      referer: req.headers["referer"] || "",
    });
  }

  if (range) {
    const parts = range.replace(/bytes=/, "").split("-");
    const start = parseInt(parts[0], 10);
    const end = parts[1] ? parseInt(parts[1], 10) : stat.size - 1;
    if (isNaN(start) || start >= stat.size || end >= stat.size) {
      res.writeHead(416, { "Content-Range": `bytes */${stat.size}` });
      res.end();
      return;
    }
    res.writeHead(206, {
      "Content-Range": `bytes ${start}-${end}/${stat.size}`,
      "Accept-Ranges": "bytes",
      "Content-Length": end - start + 1,
      "Content-Type": "application/vnd.android.package-archive",
      "Content-Disposition": `attachment; filename="${safeName}"`,
    });
    fs.createReadStream(filePath, { start, end }).pipe(res);
  } else {
    res.writeHead(200, {
      "Accept-Ranges": "bytes",
      "Content-Length": stat.size,
      "Content-Type": "application/vnd.android.package-archive",
      "Content-Disposition": `attachment; filename="${safeName}"`,
    });
    fs.createReadStream(filePath).pipe(res);
  }
}

const server = http.createServer(async (req, res) => {
  const reqUrl = new URL(req.url || "/", `http://${req.headers.host || "localhost"}`);
  const pathname = reqUrl.pathname;

  // 1. Home page (log server-side visit)
  if (req.method === "GET" && (pathname === "/" || pathname === "/index.html")) {
    const ua = req.headers["user-agent"] || "";
    const parsed = parseUserAgent(ua);
    appendEvent({
      ts: new Date().toISOString(),
      type: "VISIT",
      target: "/",
      ip: getClientIp(req),
      model: String(req.headers["sec-ch-ua-model"] || parsed.uaModel || "").replace(/"/g, "").slice(0, 64),
      ua,
      os: parsed.os,
      browser: parsed.browser,
      device: parsed.device,
      lang: (req.headers["accept-language"] || "").split(",")[0].trim(),
      referer: req.headers["referer"] || "",
    });
    const html = fs.readFileSync(path.join(WEB_DIR, "index.html"));
    res.writeHead(200, {
      "Content-Type": "text/html; charset=utf-8",
      "Accept-CH": "Sec-CH-UA-Model, Sec-CH-UA-Platform, Sec-CH-UA-Platform-Version, Sec-CH-UA-Arch",
    });
    res.end(html);
    return;
  }

  // 2. APK downloads
  if (req.method === "GET" && pathname.startsWith("/downloads/")) {
    const fileName = pathname.slice("/downloads/".length);
    serveApk(req, res, fileName);
    return;
  }

  // 3. Optional client beacon (screen, timezone, click)
  if (req.method === "POST" && pathname === "/api/track") {
    const bodyText = await collectBody(req);
    let payload = {};
    try {
      payload = JSON.parse(bodyText || "{}");
    } catch (_) {}
    const ua = req.headers["user-agent"] || "";
    const parsed = parseUserAgent(ua);
    appendEvent({
      ts: new Date().toISOString(),
      type: payload.type === "CLICK_DOWNLOAD" ? "CLICK_DOWNLOAD" : "CLIENT_INFO",
      target: String(payload.target || "/").slice(0, 120),
      ip: getClientIp(req),
      deviceId: String(payload.deviceId || "").slice(0, 32),
      model: String(payload.model || req.headers["sec-ch-ua-model"] || parsed.uaModel || "").replace(/"/g, "").slice(0, 64),
      platformVer: String(payload.platformVer || req.headers["sec-ch-ua-platform-version"] || "").replace(/"/g, "").slice(0, 24),
      arch: String(payload.arch || "").slice(0, 24),
      cores: payload.cores ? String(payload.cores).slice(0, 8) : "",
      ramGb: payload.ramGb ? String(payload.ramGb).slice(0, 8) : "",
      gpu: String(payload.gpu || "").slice(0, 80),
      ua,
      os: parsed.os,
      browser: parsed.browser,
      device: parsed.device,
      lang: String(payload.lang || (req.headers["accept-language"] || "").split(",")[0]).slice(0, 32),
      tz: String(payload.tz || "").slice(0, 64),
      screen: String(payload.screen || "").slice(0, 32),
      referer: String(payload.referer || req.headers["referer"] || "").slice(0, 256),
    });
    res.writeHead(204);
    res.end();
    return;
  }

  // 4. Admin login POST
  if (req.method === "POST" && pathname === "/api/admin/login") {
    const bodyText = await collectBody(req);
    let payload = {};
    try {
      payload = JSON.parse(bodyText || "{}");
    } catch (_) {}
    if (!safeEqual(payload.password || "", ADMIN_PASS)) {
      sendJson(res, 401, { ok: false, error: "Invalid password" });
      return;
    }
    res.writeHead(200, {
      "Content-Type": "application/json; charset=utf-8",
      "Set-Cookie": `melodia_admin=${encodeURIComponent(expectedToken())}; HttpOnly; SameSite=Lax; Path=/`,
    });
    res.end(JSON.stringify({ ok: true }));
    return;
  }

  // 5. Admin dashboard page
  if (req.method === "GET" && (pathname === "/admin" || pathname === "/admin/")) {
    const adminPath = path.join(WEB_DIR, "admin.html");
    const html = fs.readFileSync(adminPath);
    res.writeHead(200, { "Content-Type": "text/html; charset=utf-8", "Cache-Control": "no-store" });
    res.end(html);
    return;
  }

  // 6. Admin API stats
  if (req.method === "GET" && pathname === "/api/admin/stats") {
    if (!checkAdminAuth(req)) {
      sendJson(res, 401, { error: "Unauthorized" });
      return;
    }
    const events = readAllEvents();
    const visits = events.filter((e) => e.type === "VISIT");
    const downloads = events.filter((e) => e.type === "DOWNLOAD");
    const uniqueIps = new Set(events.map((e) => e.ip).filter(Boolean));
    const uniqueDevices = new Set(events.map((e) => e.deviceId).filter(Boolean));
    const apkCounts = {};
    const osCounts = {};
    const modelCounts = {};
    const countryLangCounts = {};

    for (const d of downloads) {
      apkCounts[d.target] = (apkCounts[d.target] || 0) + 1;
    }
    for (const e of visits) {
      osCounts[e.os || "Other"] = (osCounts[e.os || "Other"] || 0) + 1;
      const lang = (e.lang || "unknown").split("-")[0] || "unknown";
      countryLangCounts[lang] = (countryLangCounts[lang] || 0) + 1;
    }
    for (const e of events) {
      if (e.model) {
        modelCounts[e.model] = (modelCounts[e.model] || 0) + 1;
      }
    }

    sendJson(res, 200, {
      summary: {
        totalVisits: visits.length,
        uniqueVisitors: uniqueIps.size,
        uniqueDevices: uniqueDevices.size,
        totalDownloads: downloads.length,
        fullDownloads: downloads.filter((d) => !String(d.target).includes("-lite-")).length,
        liteDownloads: downloads.filter((d) => String(d.target).includes("-lite-")).length,
      },
      apkCounts,
      osCounts,
      modelCounts,
      langCounts: countryLangCounts,
      recentEvents: events.slice(-MAX_RETURNED_EVENTS).reverse(),
    });
    return;
  }

  // 7. Admin clear logs
  if (req.method === "POST" && pathname === "/api/admin/clear") {
    if (!checkAdminAuth(req)) {
      sendJson(res, 401, { error: "Unauthorized" });
      return;
    }
    if (fs.existsSync(DATA_FILE)) fs.writeFileSync(DATA_FILE, "", "utf8");
    sendJson(res, 200, { ok: true });
    return;
  }

  res.writeHead(404, { "Content-Type": "text/plain; charset=utf-8" });
  res.end("Not found");
});

server.listen(PORT, () => {
  console.log(`[melodia-web] Running on http://0.0.0.0:${PORT}`);
  console.log(`[melodia-web] Admin dashboard at http://localhost:${PORT}/admin`);
});
