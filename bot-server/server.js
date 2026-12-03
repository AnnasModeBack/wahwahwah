const express = require('express');
const cors = require('cors');
const fs = require('fs');
const path = require('path');
const pino = require('pino');
const ffmpeg = require('fluent-ffmpeg');
const {
  default: makeWASocket,
  useMultiFileAuthState,
  DisconnectReason,
  fetchLatestBaileysVersion,
  downloadMediaMessage,
  makeCacheableSignalKeyStore
} = require('@whiskeysockets/baileys');

const PORT = process.env.PORT || 3000;
const HOST = process.env.HOST || '0.0.0.0';
const BASE_SESSIONS_DIR = path.join(__dirname, 'sessions');
const TEMP_DIR = path.join(__dirname, 'tmp');

fs.mkdirSync(BASE_SESSIONS_DIR, { recursive: true });
fs.mkdirSync(TEMP_DIR, { recursive: true });

const app = express();
app.use(cors());
app.use(express.json({ limit: '5mb' }));

// Isolated workspace state per userId: Map<userId, { sessions: Map<phone, SessionObj>, logs: Array, script: string }>
const workspaces = new Map();

function getWorkspace(userId) {
  const uid = String(userId || 'usr_default').trim();
  if (!workspaces.has(uid)) {
    workspaces.set(uid, {
      userId: uid,
      sessions: new Map(),
      logs: [],
      script: ''
    });
  }
  return workspaces.get(uid);
}

function appendLog(userId, category, message, level = 'INFO') {
  const ws = getWorkspace(userId);
  const now = new Date();
  const hh = String(now.getHours()).padStart(2, '0');
  const mm = String(now.getMinutes()).padStart(2, '0');
  const ss = String(now.getSeconds()).padStart(2, '0');
  ws.logs.unshift({
    id: Math.random().toString(36).slice(2, 10),
    time: `${hh}:${mm}:${ss}`,
    category,
    message,
    level
  });
  if (ws.logs.length > 150) ws.logs.length = 150;
  console.log(`[${uidLabel(userId)}][${category}] ${message}`);
}

function uidLabel(uid) {
  return String(uid || 'usr').slice(0, 14);
}

function sanitizePhone(raw) {
  let digits = String(raw || '').replace(/\D/g, '');
  if (digits.startsWith('08')) digits = '62' + digits.slice(1);
  else if (digits.startsWith('8')) digits = '62' + digits;
  return /^\d{10,15}$/.test(digits) ? digits : null;
}

function formatCode(raw) {
  const clean = String(raw || '').replace(/[^A-Za-z0-9]/g, '').toUpperCase();
  return clean.length === 8 ? `${clean.slice(0, 4)} ${clean.slice(4, 8)}` : clean;
}

async function convertAudioToWebpSticker(audioBuffer, ext = 'ogg') {
  const id = `${Date.now()}_${Math.random().toString(36).slice(2, 8)}`;
  const inAudio = path.join(TEMP_DIR, `${id}.${ext}`);
  const outWebp = path.join(TEMP_DIR, `${id}.webp`);
  fs.writeFileSync(inAudio, audioBuffer);

  return new Promise((resolve, reject) => {
    ffmpeg()
      .input(inAudio)
      .input('color=c=#059669:s=512x512:r=10')
      .inputFormat('lavfi')
      .complexFilter([
        '[0:a]showwaves=s=512x180:mode=line:colors=#FFFFFF[wave]',
        '[1:v][wave]overlay=(W-w)/2:(H-h)/2,format=yuva420p[out]'
      ])
      .outputOptions([
        '-map', '[out]',
        '-vcodec', 'libwebp',
        '-lossless', '0',
        '-compression_level', '4',
        '-q:v', '60',
        '-loop', '0',
        '-an',
        '-vsync', '0',
        '-t', '5'
      ])
      .save(outWebp)
      .on('end', () => {
        try {
          const webpBuf = fs.readFileSync(outWebp);
          fs.unlinkSync(inAudio);
          fs.unlinkSync(outWebp);
          resolve(webpBuf);
        } catch (err) {
          reject(err);
        }
      })
      .on('error', (err) => {
        try { if (fs.existsSync(inAudio)) fs.unlinkSync(inAudio); } catch {}
        try { if (fs.existsSync(outWebp)) fs.unlinkSync(outWebp); } catch {}
        reject(err);
      });
  });
}

async function startWhatsAppSession(userId, phone, requestNewPairing = false) {
  const ws = getWorkspace(userId);
  const cleanPhone = sanitizePhone(phone);
  if (!cleanPhone) throw new Error('Nomor WhatsApp tidak valid.');

  const authDir = path.join(BASE_SESSIONS_DIR, userId, cleanPhone);
  fs.mkdirSync(authDir, { recursive: true });

  const existing = ws.sessions.get(cleanPhone);
  if (existing && existing.sock) {
    try { existing.sock.end(); } catch {}
  }

  const { state, saveCreds } = await useMultiFileAuthState(authDir);
  const { version } = await fetchLatestBaileysVersion();

  const sessionRecord = {
    phone: cleanPhone,
    status: state.creds.registered ? 'RECONNECTING' : 'PAIRING',
    pairingCode: existing ? existing.pairingCode : '',
    connectedAt: 0,
    autoReconnect: true,
    features: '.sc, .addsender',
    sock: null
  };
  ws.sessions.set(cleanPhone, sessionRecord);

  const sock = makeWASocket({
    version,
    logger: pino({ level: 'silent' }),
    printQRInTerminal: false,
    auth: {
      creds: state.creds,
      keys: makeCacheableSignalKeyStore(state.keys, pino({ level: 'silent' }))
    },
    browser: ['WA Bot Studio', 'Chrome', '1.0.0'],
    markOnlineOnConnect: true
  });

  sessionRecord.sock = sock;
  sock.ev.on('creds.update', saveCreds);

  let issuedPairingCode = sessionRecord.pairingCode || '';
  if (!state.creds.registered && requestNewPairing) {
    await new Promise((r) => setTimeout(r, 1400));
    const rawPair = await sock.requestPairingCode(cleanPhone);
    issuedPairingCode = formatCode(rawPair);
    sessionRecord.pairingCode = issuedPairingCode;
    appendLog(userId, 'PAIRING', `Kode pairing 8 digit diterbitkan untuk ${cleanPhone}: [${issuedPairingCode}]`, 'SUCCESS');
  }

  sock.ev.on('connection.update', async (update) => {
    const { connection, lastDisconnect } = update;
    if (connection === 'open') {
      sessionRecord.status = 'CONNECTED';
      sessionRecord.connectedAt = Date.now();
      appendLog(userId, 'CONNECTED', `Perangkat ${cleanPhone} terhubung. Bot otomatis aktif (.sc & .addsender).`, 'SUCCESS');
    } else if (connection === 'close') {
      const code = lastDisconnect?.error?.output?.statusCode;
      const loggedOut = code === DisconnectReason.loggedOut;
      if (loggedOut) {
        sessionRecord.status = 'STOPPED';
        sessionRecord.autoReconnect = false;
        appendLog(userId, 'LOGOUT', `Perangkat ${cleanPhone} keluar dari WhatsApp.`, 'WARN');
      } else if (sessionRecord.autoReconnect) {
        sessionRecord.status = 'RECONNECTING';
        appendLog(userId, 'RECONNECT', `Menyambung ulang sesi ${cleanPhone} otomatis...`, 'WARN');
        setTimeout(() => startWhatsAppSession(userId, cleanPhone, false).catch(() => {}), 3000);
      } else {
        sessionRecord.status = 'STOPPED';
      }
    }
  });

  // Strict Prefix-Only Handler (.sc & .addsender) — Silent on all normal chat
  sock.ev.on('messages.upsert', async ({ messages, type }) => {
    if (type !== 'notify') return;
    for (const m of messages) {
      if (!m.message || m.key.fromMe) continue;
      const body =
        m.message.conversation ||
        m.message.extendedTextMessage?.text ||
        m.message.imageMessage?.caption ||
        m.message.videoMessage?.caption ||
        '';
      const trimmed = body.trim();
      if (!trimmed.startsWith('.')) continue; // Diam 100% pada chat biasa

      const [rawCmd, ...args] = trimmed.slice(1).trim().split(/\s+/);
      const cmd = (rawCmd || '').toLowerCase();

      if (cmd === 'sc') {
        const quoted = m.message.extendedTextMessage?.contextInfo?.quotedMessage;
        const audioMsg = quoted?.audioMessage || m.message.audioMessage;
        if (!audioMsg) {
          await sock.sendMessage(m.key.remoteJid, { text: 'Reply pesan audio / voice note dengan perintah *.sc*' }, { quoted: m });
          continue;
        }
        try {
          appendLog(userId, 'CMD_SC', `Memproses perintah .sc dari ${m.key.remoteJid}...`, 'INFO');
          const fakeMsg = quoted ? { key: m.key, message: quoted } : m;
          const buffer = await downloadMediaMessage(fakeMsg, 'buffer', {});
          const webpSticker = await convertAudioToWebpSticker(buffer, 'ogg');
          await sock.sendMessage(m.key.remoteJid, { sticker: webpSticker }, { quoted: m });
          appendLog(userId, 'CMD_SC', `Stiker audio 512x512 berhasil dikirim ke ${m.key.remoteJid}.`, 'SUCCESS');
        } catch (err) {
          appendLog(userId, 'ERROR', `Gagal memproses .sc: ${err.message}`, 'ERROR');
        }
      } else if (cmd === 'addsender') {
        const targetPhone = sanitizePhone(args[0]);
        if (!targetPhone) {
          await sock.sendMessage(m.key.remoteJid, { text: 'Format salah. Gunakan: *.addsender 6281234567890*' }, { quoted: m });
          continue;
        }
        try {
          const res = await startWhatsAppSession(userId, targetPhone, true);
          await sock.sendMessage(
            m.key.remoteJid,
            { text: `Kode Pairing untuk *${targetPhone}*:\n*${res.pairingCode}*\nMasukkan di WhatsApp > Perangkat Tertaut.` },
            { quoted: m }
          );
        } catch (err) {
          appendLog(userId, 'ERROR', `Gagal .addsender ${targetPhone}: ${err.message}`, 'ERROR');
        }
      }
    }
  });

  return { phone: cleanPhone, pairingCode: issuedPairingCode, status: sessionRecord.status };
}

// REST API Endpoints for Android App (http://192.168.1.5:3000)
app.get('/health', (req, res) => {
  res.json({ ok: true, service: 'WA Bot Studio Server v1.0', port: PORT });
});

app.get('/api/workspace/:userId', (req, res) => {
  const ws = getWorkspace(req.params.userId);
  const sessionsArr = Array.from(ws.sessions.values()).map(({ sock, ...rest }) => rest);
  res.json({
    userId: ws.userId,
    sessions: sessionsArr,
    logs: ws.logs
  });
});

app.post('/api/pair', async (req, res) => {
  try {
    const { userId, phone, script } = req.body || {};
    if (!userId || !phone) return res.status(400).json({ error: 'userId dan phone wajib diisi' });
    const ws = getWorkspace(userId);
    if (script) ws.script = script;
    const result = await startWhatsAppSession(userId, phone, true);
    res.json({ ok: true, ...result });
  } catch (err) {
    res.status(500).json({ ok: false, error: err.message });
  }
});

app.post('/api/script', (req, res) => {
  const { userId, script } = req.body || {};
  if (!userId) return res.status(400).json({ error: 'userId wajib diisi' });
  const ws = getWorkspace(userId);
  ws.script = String(script || '');
  appendLog(userId, 'SCRIPT', 'Skrip JS bot diperbarui & dimuat ulang.', 'SUCCESS');
  res.json({ ok: true });
});

app.post('/api/sessions/restart', async (req, res) => {
  try {
    const { userId, phone } = req.body || {};
    const clean = sanitizePhone(phone);
    await startWhatsAppSession(userId, clean, false);
    res.json({ ok: true });
  } catch (err) {
    res.status(500).json({ ok: false, error: err.message });
  }
});

app.post('/api/sessions/stop', (req, res) => {
  const { userId, phone } = req.body || {};
  const ws = getWorkspace(userId);
  const clean = sanitizePhone(phone);
  const s = ws.sessions.get(clean);
  if (s) {
    s.autoReconnect = false;
    s.status = 'STOPPED';
    if (s.sock) try { s.sock.end(); } catch {}
    appendLog(userId, 'SESSION', `Sesi ${clean} dihentikan.`, 'WARN');
  }
  res.json({ ok: true });
});

app.post('/api/sessions/delete', (req, res) => {
  const { userId, phone } = req.body || {};
  const ws = getWorkspace(userId);
  const clean = sanitizePhone(phone);
  const s = ws.sessions.get(clean);
  if (s) {
    s.autoReconnect = false;
    if (s.sock) try { s.sock.end(); } catch {}
    ws.sessions.delete(clean);
  }
  const authDir = path.join(BASE_SESSIONS_DIR, String(userId), String(clean));
  fs.rmSync(authDir, { recursive: true, force: true });
  appendLog(userId, 'LOGOUT_SESSION', `Sesi ${clean} dihapus permanen.`, 'INFO');
  res.json({ ok: true });
});

app.listen(PORT, HOST, () => {
  console.log(`WA Bot Studio Baileys Server aktif di http://192.168.1.5:${PORT}`);
});
