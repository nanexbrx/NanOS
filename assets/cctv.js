'use strict';
// Live view of Bardi (Tuya) cameras, from anywhere. Runs inside Tuya's own camera site (IPC Terminal), so it uses the
// sign-in made there by scanning the QR code with the Bardi app; NanOS never sees or stores a password. Messages to a
// camera travel over Tuya's MQTT server, the picture over WebRTC, straight from the camera or through Tuya's relay.

// ---- Tuya's site ----

const Tuya = {
  async post(path, body) {
    const csrf = (document.cookie.match(/csrf-token=([^;]+)/) || [])[1];
    const headers = {'Content-Type': 'application/json;charset=utf-8'};
    if (csrf) headers['csrf-token'] = decodeURIComponent(csrf);
    const r = await fetch(path, {method: 'POST', headers, body: JSON.stringify(body || {}), signal: AbortSignal.timeout(12000)});
    if (r.redirected && r.url.includes('/login')) {
      const e = new Error('Belum masuk');
      e.signedOut = true;
      throw e;
    }
    const j = await r.json();
    if (!j.success) throw new Error(j.errorMsg || 'Tuya menolak permintaan');
    return j.result;
  },

  /** Every camera of every home on the account. */
  async cameras() {
    const out = [], seen = new Set();
    const homes = await this.post('/api/new/common/homeList');
    const lists = await Promise.all(homes.map(h => this.post('/api/new/common/roomList', {homeId: String(h.gid)}).catch(() => [])));
    homes.forEach((home, i) => {
      for (const room of lists[i] || []) for (const d of room.deviceList || []) {
        if (d.category !== 'sp' || seen.has(d.deviceId)) continue;
        seen.add(d.deviceId);
        out.push({id: d.deviceId, name: d.deviceName, home: home.name, online: d.online !== false});
      }
    });
    return out;
  },

  /** The message server differs per region; the site's own page names it. */
  async broker() {
    const known = localStorage.getItem('nanos.broker');
    if (known) return known;
    try {
      const m = (await (await fetch('/login')).text()).match(/"mqtt":"([a-z0-9.:\/-]+)"/i);
      if (m) { localStorage.setItem('nanos.broker', 'wss://' + m[1]); return 'wss://' + m[1]; }
    } catch (e) { /* use the usual one */ }
    return 'wss://m1.tuyaus.com:443/mqtt';
  },

  /** What is needed to call a camera. Always asked anew: a camera does not answer to keys that were used before. */
  config(id) {
    return this.post('/api/jarvis/config', {devId: id, clientTraceId: Math.random().toString(16).slice(2)});
  },
};

// ---- one line to Tuya's message server, shared by every camera ----

const Line = {
  sessions: new Map(),      // session id -> Live
  open() {
    if (this.now) return this.now;
    const mine = this.now = (async () => {
      const [account, broker] = await Promise.all([Tuya.post('/api/jarvis/mqtt'), Tuya.broker()]);
      const mqtt = new Mqtt(broker, 'web_' + account.msid, account.password, '/av/u/' + account.msid, m => {
        this.heard = performance.now();
        const d = m.data || {}, h = d.header || {}, live = this.sessions.get(h.sessionid);
        if (live) live.hear(h.type, d.msg || {});
      }, () => {
        if (this.now === mine) this.now = null;
        for (const live of [...this.sessions.values()]) live.lineLost();
      });
      try { await mqtt.ready; } catch (e) { localStorage.removeItem('nanos.broker'); throw e; }
      return {mqtt, msid: account.msid};
    })();
    mine.catch(() => { if (this.now === mine) this.now = null; });
    return mine;
  },
};

// ---- just enough MQTT 3.1.1 ----

class Mqtt {
  constructor(url, user, password, topic, onMessage, onClose) {
    this.id = 1;
    this.rest = new Uint8Array(0);
    this.onMessage = onMessage;
    this.ready = new Promise((ok, fail) => {
      const ws = this.ws = new WebSocket(url, 'mqtt');
      ws.binaryType = 'arraybuffer';
      const late = setTimeout(() => { fail(new Error('Server Tuya tidak menjawab')); ws.close(); }, 15000);
      ws.onopen = () => this.send(0x10, [...str('MQTT'), 4, 0xC2, 0, 60, ...str(user), ...str(user), ...str(password)]);
      ws.onclose = () => { clearTimeout(late); clearInterval(this.beat); fail(new Error('Server Tuya terputus')); onClose(); };
      ws.onmessage = e => this.read(new Uint8Array(e.data), type => {
        if (type === 2) {
          this.beat = setInterval(() => this.send(0xC0, []), 45000);
          this.send(0x82, [0, this.id++, ...str(topic), 1]);
        } else if (type === 9) { clearTimeout(late); ok(); }
      });
    });
    this.ready.catch(() => {});
  }

  send(head, body) {
    if (this.ws.readyState !== 1) return;
    const size = [];
    let n = body.length;
    do { let b = n % 128; n = n >> 7; size.push(n ? b | 128 : b); } while (n);
    this.ws.send(new Uint8Array([head, ...size, ...body]));
  }

  publish(topic, message) {
    const id = this.id = this.id % 65000 + 1;
    this.send(0x32, [...str(topic), id >> 8, id & 255, ...new TextEncoder().encode(JSON.stringify(message))]);
  }

  read(data, onType) {
    const all = new Uint8Array(this.rest.length + data.length);
    all.set(this.rest);
    all.set(data, this.rest.length);
    let at = 0;
    for (;;) {
      let size = 0, shift = 0, i = at + 1, b = 128;
      while (b & 128 && i < all.length) { b = all[i++]; size |= (b & 127) << shift; shift += 7; }
      if (b & 128 || i + size > all.length) break;
      const type = all[at] >> 4, qos = all[at] >> 1 & 3, body = all.subarray(i, i + size);
      if (type === 2 && body[1]) { this.ws.close(); break; }
      if (type === 3) {
        let p = 2 + (body[0] << 8 | body[1]);
        if (qos) { this.send(0x40, [body[p], body[p + 1]]); p += 2; }
        try { this.onMessage(JSON.parse(new TextDecoder().decode(body.subarray(p)))); } catch (e) { /* not for us */ }
      } else onType(type);
      at = i + size;
    }
    this.rest = all.slice(at);
  }

  close() { clearInterval(this.beat); try { this.ws.close(); } catch (e) { /* already closed */ } }
}

function str(s) {
  const b = new TextEncoder().encode(s);
  return [b.length >> 8, b.length & 255, ...b];
}

// ---- one camera ----

class Live {
  /** @param sharp ask for the full-size picture. @param on {playing(), trouble(message, signedOut)} */
  constructor(camera, sharp, on) {
    this.camera = camera;
    this.sharp = sharp;
    this.on = on;
    this.began = performance.now();
    this.answered = this.playing = false;
    this.step = 'menyiapkan';
    this.early = [];
    this.session = Math.random().toString(36).slice(2, 8).padEnd(6, '0');
    const v = this.video = document.createElement('video');
    v.muted = v.autoplay = v.playsInline = true;
    v.onplaying = () => {
      if (this.over || this.playing) return;
      this.playing = true;
      clearTimeout(this.late);
      clearTimeout(this.quiet);
      this.on.playing();
    };
    document.body.append(v);
    this.late = setTimeout(() => this.fail(this.camera.online ? 'Kamera tidak menjawab' : 'Kamera sedang offline'), 25000);
    this.start().catch(e => this.fail(e.message, e.signedOut));
  }

  async start() {
    Line.sessions.set(this.session, this);
    const [cfg, line] = await Promise.all([Tuya.config(this.camera.id), Line.open()]);
    if (this.over) return;
    this.cfg = cfg;
    this.line = line;
    let skill = {};
    try { skill = JSON.parse(cfg.skill); } catch (e) { /* plain camera */ }
    const main = (skill.videos || []).find(v => v.streamType === 2);
    // The sharp picture of some cameras is H.265, which WebRTC players do not take.
    this.canSharp = !!main && main.codecType === 2;
    this.canSwitch = !!(skill.webrtc & 32);
    const wantSharp = this.sharp && this.canSharp;

    const ices = (cfg.p2pConfig || {}).ices || [];
    const pc = this.pc = new RTCPeerConnection({iceServers: ices.map(i => ({urls: i.urls, username: i.username, credential: i.credential})), bundlePolicy: 'max-bundle'});
    pc.addTransceiver('audio', {direction: 'recvonly'});      // audio first, or the camera's answer comes back broken
    pc.addTransceiver('video', {direction: 'recvonly'});
    const stream = new MediaStream();
    pc.ontrack = e => {
      // Sound is never played, and leaving it out keeps the TV's audio free for music.
      if (e.track.kind !== 'video') return;
      stream.addTrack(e.track);
      this.video.srcObject = stream;
      this.video.play().catch(() => {});
    };
    pc.onconnectionstatechange = () => {
      if (pc.connectionState === 'connected') this.step = 'tersambung';
      if (pc.connectionState === 'connected' && this.canSwitch) this.resolution(this.sharp);
      if (pc.connectionState === 'failed') this.fail('Sambungan ke kamera gagal');
    };

    const waiting = [];
    let offered = false;
    const candidate = c => this.tell('candidate', 302, {mode: 'webrtc', candidate: 'a=' + c});
    pc.onicecandidate = e => {
      if (!e.candidate || !e.candidate.candidate) return;
      if (offered) candidate(e.candidate.candidate); else waiting.push(e.candidate.candidate);
    };
    const offer = await pc.createOffer();
    await pc.setLocalDescription(offer);
    if (this.over) return;
    // Cameras refuse messages over 8 KB, and these lines are the ones they do not need.
    const sdp = offer.sdp.replace(/\r\na=extmap[^\r\n]*/g, '');
    this.offered = performance.now();
    this.quiet = setTimeout(() => this.unanswered(), 7000);
    this.step = 'memanggil kamera';
    this.tell('offer', 302, {mode: 'webrtc', sdp, stream_type: wantSharp ? 0 : 1, auth: cfg.auth, datachannel_enable: false, token: ices});
    offered = true;
    waiting.splice(0).forEach(candidate);
  }

  /** A message from the camera. */
  async hear(type, msg) {
    if (this.over || !this.pc) return;
    const add = c => this.pc.addIceCandidate({candidate: c, sdpMid: '0', sdpMLineIndex: 0}).catch(() => {});
    if (type === 'answer') {
      try {
        // Cameras offer two-way sound; NanOS only listens, and the player insists that both sides agree.
        await this.pc.setRemoteDescription({type: 'answer', sdp: msg.sdp.replace(/a=sendrecv/g, 'a=sendonly')});
      } catch (e) { this.fail('Jawaban kamera tidak bisa dibaca'); return; }
      this.answered = true;
      this.step = 'dijawab';
      clearTimeout(this.quiet);
      // Once answered, the picture is due within seconds; calling again beats waiting.
      this.quiet = setTimeout(() => { if (!this.playing) this.fail('Gambar tidak datang'); }, 12000);
      this.early.splice(0).forEach(add);
    } else if (type === 'candidate' && msg.candidate) {
      const c = msg.candidate.replace(/^a=/, '').trim();
      if (this.answered) add(c); else this.early.push(c);
    } else if (type === 'disconnect') this.fail(this.camera.online ? 'Kamera memutus sambungan' : 'Kamera sedang offline');
  }

  /** Cameras answer within a second or two. If nothing at all came in, the line itself may be dead without saying so. */
  unanswered() {
    if (!(Line.heard > this.offered)) this.line.mqtt.close();
    this.fail(this.camera.online ? 'Kamera tidak menjawab' : 'Kamera sedang offline');
  }

  /** The picture does not travel over the line, so a camera that is already connected keeps going. */
  lineLost() {
    if (!this.pc || this.pc.connectionState !== 'connected') this.fail('Server Tuya terputus');
  }

  tell(type, protocol, msg) {
    if (!this.line) return;
    this.line.mqtt.publish('/av/moto/' + this.cfg.motoId + '/u/' + this.camera.id, {
      protocol, pv: '2.2', t: Math.floor(Date.now() / 1000),
      data: {header: {type, from: this.line.msid, to: this.camera.id, sub_dev_id: '', sessionid: this.session, moto_id: this.cfg.motoId, tid: ''}, msg},
    });
  }

  /** Changes sharpness without reconnecting. False if this camera cannot. */
  resolution(sharp) {
    if (this.sharp !== sharp && this.pc && this.canSharp && (!this.canSwitch || this.line.mqtt.ws.readyState !== 1)) return false;
    this.sharp = sharp;
    if (this.canSharp && this.canSwitch) this.tell('resolution', 312, {mode: 'webrtc', cmdValue: sharp ? 0 : 1});
    return true;
  }

  fail(message, signedOut) {
    if (this.over) return;
    this.stop();
    this.on.trouble(message, signedOut);
  }

  stop() {
    if (this.over) return;
    this.over = true;
    clearTimeout(this.late);
    clearTimeout(this.quiet);
    Line.sessions.delete(this.session);
    this.tell('disconnect', 302, {mode: 'webrtc'});
    if (this.pc) this.pc.close();
    this.video.srcObject = null;
    this.video.remove();
  }
}

// ---- the picture; CctvPanel draws everything around it and tells this what to show ----

const Viewer = {
  cameras: [], id: null, sharp: false, tries: 0,
  // camera id -> Live. Never more than the one on screen: with a second one open, the TV left the chosen one waiting.
  lives: new Map(),

  async open() {
    this.still = document.querySelector('img');
    this.canvas = document.createElement('canvas');
    let before = localStorage.getItem('nanos.cameras');
    if (before) this.list(JSON.parse(before));
    Line.open().catch(() => {});
    try {
      const cameras = await Tuya.cameras(), now = JSON.stringify(cameras);
      NanOS.signedIn();
      if (now === before) return;
      localStorage.setItem('nanos.cameras', now);
      this.list(cameras);
    } catch (e) {
      if (e.signedOut) this.signedOut();
      else if (!before) NanOS.status('Server Tuya tidak bisa dihubungi. Tekan OK untuk coba lagi.');
    }
  },

  list(cameras) {
    this.cameras = cameras;
    for (const [id, live] of this.lives) if (!cameras.some(c => c.id === id)) this.drop(id, live);
    NanOS.cameras(JSON.stringify(cameras.map(c => ({name: c.name, home: c.home, online: c.online}))));
  },

  async signedOut() {
    if (this.gone) return;
    this.gone = true;
    this.halt();
    // Ask once more before throwing the sign-in away: scanning the code again is a chore, a second look is not.
    await new Promise(r => setTimeout(r, 1500));
    let sure = true;
    try { await Tuya.post('/api/new/common/homeList'); sure = false; } catch (e) { sure = !!e.signedOut; }
    if (!sure) {
      this.gone = false;
      const i = this.cameras.findIndex(c => c.id === this.id);
      if (i >= 0) this.show(i, this.sharp);
      else NanOS.status('Server Tuya tidak bisa dihubungi. Tekan OK untuk coba lagi.');
      return;
    }
    localStorage.removeItem('nanos.cameras');
    NanOS.signedOut();
  },

  show(i, sharp) {
    const camera = this.cameras[i];
    if (!camera || this.gone) return;
    this.keep();
    clearTimeout(this.soon);
    clearTimeout(this.next);
    for (const [id, other] of this.lives) if (id !== camera.id) this.drop(id, other);
    this.id = camera.id;
    this.sharp = sharp;
    this.tries = 0;
    this.asked = performance.now();
    let live = this.lives.get(camera.id);
    if (live && live.sharp !== sharp && !live.resolution(sharp)) { this.drop(camera.id, live); live = null; }
    this.draw();
    if (live && live.playing) this.settled();
    // Wait a moment, so passing over a camera does not wake it.
    else if (!live) this.soon = setTimeout(() => this.connect(camera), 200);
  },

  /** The camera on screen: its picture, or its last one until that arrives. */
  draw() {
    const live = this.lives.get(this.id), on = !!live && live.playing;
    for (const l of this.lives.values()) l.video.classList.toggle('shown', on && l === live);
    const old = on ? '' : NanOS.still(this.id);
    this.still.classList.toggle('shown', !!old);
    if (old) this.still.src = old;
    const camera = this.cameras.find(c => c.id === this.id), off = camera && !camera.online;
    NanOS.status(on ? '' : (old ? 'Gambar terakhir\n' : '') + (off ? 'Kamera ini sedang offline. Cek listrik atau Wi-Fi di lokasinya.' : 'Menyambungkan…'));
  },

  connect(camera) {
    const mine = () => this.id === camera.id;
    for (const [id, other] of this.lives) this.drop(id, other);
    this.draw();
    const live = new Live(camera, mine() && this.sharp, {
      playing: () => {
        if (!mine()) return;
        this.tries = 0;
        this.draw();
        this.settled();
      },
      trouble: (message, signedOut) => {
        this.lives.delete(camera.id);
        if (signedOut) { this.signedOut(); return; }
        if (!mine()) return;
        this.draw();
        NanOS.log(this.label() + live.step + ', gagal setelah ' + Math.round(performance.now() - this.asked) + ' ms: ' + message);
        if (camera.online) NanOS.status(message + '. Mencoba lagi…');
        this.soon = setTimeout(() => this.connect(camera), Math.min(30000, 1000 * 2 ** this.tries++));
      },
    });
    this.lives.set(camera.id, live);
  },

  /** The picture is there: remember it soon, for the next visit. */
  settled() {
    NanOS.log(this.label() + 'gambar tampil setelah ' + Math.round(performance.now() - this.asked) + ' ms');
    this.next = setTimeout(() => this.keep(), 700);
  },

  label() { return 'kamera ' + (this.cameras.findIndex(c => c.id === this.id) + 1) + ': '; },

  drop(id, live) {
    live.stop();
    this.lives.delete(id);
  },

  /** Hands the picture on screen to NanOS, which holds it in memory only. */
  keep() {
    const live = this.lives.get(this.id), v = live && live.video;
    if (!v || !live.playing || !v.videoWidth) return;
    this.canvas.width = 640;
    this.canvas.height = Math.round(640 * v.videoHeight / v.videoWidth);
    try {
      this.canvas.getContext('2d').drawImage(v, 0, 0, this.canvas.width, this.canvas.height);
      NanOS.keep(this.id, this.canvas.toDataURL('image/jpeg', 0.7));
    } catch (e) { /* no picture to keep */ }
  },

  sharpen(on) {
    this.sharp = on;
    const live = this.lives.get(this.id);
    if (!live || live.resolution(on)) return;
    this.keep();
    this.drop(this.id, live);
    this.draw();
    this.connect(live.camera);
  },

  halt() {
    this.keep();
    clearTimeout(this.soon);
    clearTimeout(this.next);
    for (const [id, live] of this.lives) this.drop(id, live);
    this.still.classList.remove('shown');
  },
};
