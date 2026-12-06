'use strict';

const vm = require('node:vm');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');

const SCRIPT_PATH = path.resolve(__dirname, '../../main/assets/xbox_optimizer.js');
const SCRIPT_SRC = fs.readFileSync(SCRIPT_PATH, 'utf8');

function createMockDom() {
  const listeners = new Map();
  const videos = [];
  const headChildren = [];
  const classSet = new Set();

  const documentElement = {
    tagName: 'HTML',
    classList: {
      add(cls) {
        classSet.add(cls);
      },
      remove(cls) {
        classSet.delete(cls);
      },
      contains(cls) {
        return classSet.has(cls);
      },
    },
  };

  const head = {
    appendChild(el) {
      headChildren.push(el);
      return el;
    },
  };

  const document = {
    head,
    documentElement,
    createElement(tag) {
      return { tagName: tag.toUpperCase(), id: '', textContent: '' };
    },
    getElementById(id) {
      return headChildren.find((el) => el.id === id) || null;
    },
    getElementsByTagName(tag) {
      if (String(tag).toLowerCase() === 'video') return videos;
      return [];
    },
    querySelectorAll() {
      return [];
    },
    addEventListener(type, fn, capture) {
      if (!listeners.has(type)) listeners.set(type, []);
      listeners.get(type).push({ fn, capture: Boolean(capture) });
    },
    dispatchEvent(event) {
      const list = listeners.get(event.type) || [];
      for (const entry of list) {
        entry.fn(event);
      }
    },
  };

  return { document, videos, headChildren, listeners, classSet };
}

function createEnv(options = {}) {
  const dom = createMockDom();
  const recvCodecs = options.recvCodecs || [
    { mimeType: 'video/AV1' },
    { mimeType: 'video/H265' },
    { mimeType: 'video/VP8' },
    { mimeType: 'video/H264', sdpFmtpLine: 'level-asymmetry-allowed=1;packetization-mode=1;profile-level-id=4d001f' },
    { mimeType: 'video/H264', sdpFmtpLine: 'level-asymmetry-allowed=1;packetization-mode=1;profile-level-id=42e01f' },
    { mimeType: 'video/H264', sdpFmtpLine: 'level-asymmetry-allowed=1;packetization-mode=1;profile-level-id=64001f' },
    { mimeType: 'video/VP9', sdpFmtpLine: 'profile-id=0' },
    { mimeType: 'video/rtx' },
    { mimeType: 'video/red' },
    { mimeType: 'video/ulpfec' },
  ];

  const sendCodecs = options.sendCodecs || [
    { mimeType: 'video/VP8' },
    { mimeType: 'video/H264', sdpFmtpLine: 'level-asymmetry-allowed=1;packetization-mode=1;profile-level-id=4d001f' },
    { mimeType: 'video/H264', sdpFmtpLine: 'level-asymmetry-allowed=1;packetization-mode=1;profile-level-id=42e01f' },
    { mimeType: 'video/H264', sdpFmtpLine: 'level-asymmetry-allowed=1;packetization-mode=1;profile-level-id=64001f' },
    { mimeType: 'video/VP9', sdpFmtpLine: 'profile-id=0' },
    { mimeType: 'video/rtx' },
    { mimeType: 'video/red' },
    { mimeType: 'video/ulpfec' },
  ];

  class MockRTCSessionDescription {
    constructor(init) {
      this.type = init.type;
      this.sdp = init.sdp;
    }
  }

  class MockRTCPeerConnection {
    constructor(config, constraints) {
      this.config = config;
      this.constraints = constraints;
      this._transceivers = [];
      this.remoteCalls = [];
      this.offerCalls = [];
      this.answerCalls = [];
    }
    static generateCertificate() {
      return 'cert-ok';
    }
    getTransceivers() {
      return this._transceivers;
    }
    addTransceiver(kindOrTrack, init = {}) {
      const kind = typeof kindOrTrack === 'string' ? kindOrTrack : kindOrTrack.kind;
      const t = {
        direction: init.direction || 'sendrecv',
        receiver: { track: { kind } },
        sender: { track: kind === 'video' && init.direction === 'recvonly' ? null : { kind } },
        codecPreferences: null,
        setCodecPreferences(codecs) {
          this.codecPreferences = codecs;
        },
      };
      this._transceivers.push(t);
      return t;
    }
    createOffer(...args) {
      this.offerCalls.push(args);
      const sdp = options.offerSdp || 'v=0\r\nm=video 9 UDP/TLS/RTP/SAVPF 96 97\r\nc=IN IP4 0.0.0.0\r\na=rtpmap:96 VP8/90000\r\na=rtpmap:97 VP9/90000\r\n';
      const desc = new MockRTCSessionDescription({ type: 'offer', sdp });
      if (typeof args[0] === 'function') {
        args[0](desc);
        return undefined;
      }
      return Promise.resolve(desc);
    }
    createAnswer(...args) {
      this.answerCalls.push(args);
      const sdp = options.answerSdp || 'v=0\r\nm=video 9 UDP/TLS/RTP/SAVPF 96\r\nc=IN IP4 0.0.0.0\r\na=rtpmap:96 VP9/90000\r\n';
      const desc = new MockRTCSessionDescription({ type: 'answer', sdp });
      if (typeof args[0] === 'function') {
        args[0](desc);
        return undefined;
      }
      return Promise.resolve(desc);
    }
    setRemoteDescription(...args) {
      this.remoteCalls.push(args);
      if (typeof args[1] === 'function') {
        args[1]('callback-ok');
        return undefined;
      }
      return Promise.resolve('promise-ok');
    }
  }

  class MockAudioContext {
    constructor(opts) {
      this.receivedOptions = opts;
    }
  }

  const nativePlayCalls = [];
  class MockHTMLMediaElement {
    play() {
      nativePlayCalls.push(this);
      return Promise.resolve('native-play');
    }
  }

  class MockHTMLImageElement {
    constructor() {
      this._src = '';
      this.attrs = {};
      this.decoding = '';
      this.loading = '';
    }
    get src() {
      return this._src;
    }
    set src(v) {
      this._src = String(v);
    }
    setAttribute(name, value) {
      this.attrs[name] = String(value);
      if (name === 'src') this._src = String(value);
    }
  }

  const windowObj = {
    devicePixelRatio: 2,
    RTCSessionDescription: MockRTCSessionDescription,
    RTCPeerConnection: MockRTCPeerConnection,
    webkitRTCPeerConnection: options.distinctWebkitRTC ? class WebkitRTC extends MockRTCPeerConnection {} : MockRTCPeerConnection,
    RTCRtpReceiver: {
      getCapabilities(kind) {
        return kind === 'video' ? { codecs: recvCodecs } : null;
      },
    },
    RTCRtpSender: {
      getCapabilities(kind) {
        return kind === 'video' ? { codecs: sendCodecs } : null;
      },
    },
    AudioContext: MockAudioContext,
    webkitAudioContext: MockAudioContext,
    HTMLMediaElement: MockHTMLMediaElement,
    HTMLImageElement: MockHTMLImageElement,
    URL,
    Promise,
    Array,
    Object,
    Symbol,
    Set,
    String,
    Number,
    Boolean,
    Reflect,
  };

  const sandbox = {
    window: windowObj,
    document: dom.document,
    HTMLMediaElement: MockHTMLMediaElement,
    HTMLImageElement: MockHTMLImageElement,
    URL,
    Promise,
    Array,
    Object,
    Symbol,
    Set,
    String,
    Number,
    Boolean,
    Reflect,
    console,
  };
  if ('cfg' in options) {
    sandbox.__omnicastCfg = options.cfg;
  }

  const context = vm.createContext(sandbox);
  vm.runInContext(SCRIPT_SRC, context, { filename: 'xbox_optimizer.js' });

  return {
    context,
    window: windowObj,
    dom,
    MockRTCPeerConnection,
    MockRTCSessionDescription,
    MockAudioContext,
    MockHTMLMediaElement,
    MockHTMLImageElement,
    nativePlayCalls,
  };
}

const tests = [];
function test(name, fn) {
  tests.push({ name, fn });
}

test('idempotency via non-enumerable Symbol guard, no window config globals, no devicePixelRatio override', () => {
  const env = createEnv();
  const guard = Symbol.for('omnicast.xbox.optimizer');

  assert.equal(env.window[guard], true);
  const desc = Object.getOwnPropertyDescriptor(env.window, guard);
  assert.equal(desc.enumerable, false);
  assert.equal('__omnicastXboxConfig' in env.window, false);
  assert.equal('__omnicastOptimizerInstalled' in env.window, false);
  assert.equal(env.window.devicePixelRatio, 2);

  const wrappedRtcBefore = env.window.RTCPeerConnection;
  const wrappedAcBefore = env.window.AudioContext;
  // Re-run script a second time in the same context.
  vm.runInContext(SCRIPT_SRC, env.context, { filename: 'xbox_optimizer.js' });

  assert.equal(env.window.RTCPeerConnection, wrappedRtcBefore);
  assert.equal(env.window.AudioContext, wrappedAcBefore);
  assert.equal(env.dom.headChildren.length, 1);
});

test('RTCPeerConnection and distinct webkitRTCPeerConnection preserve prototype, statics, and instanceof', () => {
  const env = createEnv({ distinctWebkitRTC: true });

  assert.equal(env.window.RTCPeerConnection.generateCertificate(), 'cert-ok');
  assert.equal(env.window.webkitRTCPeerConnection.generateCertificate(), 'cert-ok');
  assert.notEqual(env.window.RTCPeerConnection, env.window.webkitRTCPeerConnection);

  const pc = new env.window.RTCPeerConnection({ iceServers: [] });
  assert.equal(pc instanceof env.window.RTCPeerConnection, true);
  assert.equal(pc instanceof env.MockRTCPeerConnection, true);

  const wpc = new env.window.webkitRTCPeerConnection();
  assert.equal(wpc instanceof env.window.webkitRTCPeerConnection, true);
  assert.equal(wpc instanceof env.MockRTCPeerConnection, true);

  class SubPC extends env.window.RTCPeerConnection {}
  const sub = new SubPC();
  assert.equal(sub instanceof SubPC, true);
  assert.equal(sub instanceof env.window.RTCPeerConnection, true);
  assert.equal(sub instanceof env.MockRTCPeerConnection, true);
});

test('setCodecPreferences orders VP9 -> H264 CB -> H264 Main -> other H264 -> other -> rtx/red/ulpfec and intersects sendrecv with sender', () => {
  const env = createEnv();
  const pc = new env.window.RTCPeerConnection();

  const recvOnly = pc.addTransceiver('video', { direction: 'recvonly' });
  const sendRecv = pc.addTransceiver('video', { direction: 'sendrecv' });
  const audio = pc.addTransceiver('audio', { direction: 'recvonly' });

  assert.equal(audio.codecPreferences, null);

  // recvonly keeps decode-only codecs (AV1, H265)
  const recvOrder = Array.from(recvOnly.codecPreferences, (c) => `${c.mimeType}:${c.sdpFmtpLine || ''}`);
  assert.deepEqual(recvOrder, [
    'video/VP9:profile-id=0',
    'video/H264:level-asymmetry-allowed=1;packetization-mode=1;profile-level-id=42e01f',
    'video/H264:level-asymmetry-allowed=1;packetization-mode=1;profile-level-id=4d001f',
    'video/H264:level-asymmetry-allowed=1;packetization-mode=1;profile-level-id=64001f',
    'video/AV1:',
    'video/H265:',
    'video/VP8:',
    'video/rtx:',
    'video/red:',
    'video/ulpfec:',
  ]);

  // sendrecv intersects with RTCRtpSender capabilities -> excludes decode-only AV1/H265!
  const sendRecvOrder = Array.from(sendRecv.codecPreferences, (c) => `${c.mimeType}:${c.sdpFmtpLine || ''}`);
  assert.deepEqual(sendRecvOrder, [
    'video/VP9:profile-id=0',
    'video/H264:level-asymmetry-allowed=1;packetization-mode=1;profile-level-id=42e01f',
    'video/H264:level-asymmetry-allowed=1;packetization-mode=1;profile-level-id=4d001f',
    'video/H264:level-asymmetry-allowed=1;packetization-mode=1;profile-level-id=64001f',
    'video/VP8:',
    'video/rtx:',
    'video/red:',
    'video/ulpfec:',
  ]);
});

test('setCodecPreferences also applies on createOffer/createAnswer/setRemoteDescription and tolerates InvalidAccessError', async () => {
  const env = createEnv();
  const pc = new env.window.RTCPeerConnection();

  let throwingCalled = 0;
  const throwingTransceiver = {
    direction: 'sendrecv',
    receiver: { track: { kind: 'video' } },
    sender: { track: { kind: 'video' } },
    setCodecPreferences() {
      throwingCalled++;
      throw new Error('InvalidAccessError');
    },
  };
  let goodCalls = 0;
  const goodTransceiver = {
    direction: 'recvonly',
    receiver: { track: null },
    sender: { track: { kind: 'video' } },
    setCodecPreferences(list) {
      goodCalls++;
      this.lastList = list;
    },
  };
  // Note: sender.track.kind === 'video' with direction 'recvonly' or 'sendonly'
  goodTransceiver.direction = 'recvonly';
  pc._transceivers.push(throwingTransceiver, goodTransceiver);

  await pc.createOffer();
  assert.equal(throwingCalled, 1);
  assert.equal(goodCalls, 1);

  await pc.createAnswer();
  assert.equal(goodCalls, 2);

  await pc.setRemoteDescription({ type: 'offer', sdp: 'v=0\r\nm=video 9 UDP/TLS/RTP/SAVPF 96\r\nc=IN IP4 0.0.0.0\r\n' });
  assert.equal(goodCalls, 3);
});

test('createOffer & createAnswer (Promise + callback) cap b=AS:8000 with CRLF, preserve PT order & RTCSessionDescription', async () => {
  const offerSdp = [
    'v=0',
    'm=audio 9 UDP/TLS/RTP/SAVPF 111',
    'c=IN IP4 0.0.0.0',
    'a=rtpmap:111 opus/48000/2',
    'm=video 9 UDP/TLS/RTP/SAVPF 96 97',
    'c=IN IP4 0.0.0.0',
    'a=rtpmap:96 VP8/90000',
    'a=rtpmap:97 VP9/90000',
    '',
  ].join('\n');

  const env = createEnv({ offerSdp });
  const pc = new env.window.RTCPeerConnection();

  // Promise form
  const offer = await pc.createOffer({ offerToReceiveVideo: true });
  assert.equal(offer instanceof env.MockRTCSessionDescription, true);
  assert.equal(offer.sdp.includes('\r\n'), true);
  // Raw PT order untouched (96 97 remains 96 97)
  assert.equal(offer.sdp.includes('m=video 9 UDP/TLS/RTP/SAVPF 96 97\r\nc=IN IP4 0.0.0.0\r\nb=AS:8000\r\n'), true);
  // m=audio untouched (no b=AS added)
  assert.equal(offer.sdp.includes('m=audio 9 UDP/TLS/RTP/SAVPF 111\r\nc=IN IP4 0.0.0.0\r\na=rtpmap:111 opus/48000/2\r\n'), true);

  // Callback form for createOffer & createAnswer
  let cbOffer;
  pc.createOffer((d) => { cbOffer = d; }, () => {}, { iceRestart: true });
  assert.equal(cbOffer instanceof env.MockRTCSessionDescription, true);
  assert.equal(cbOffer.sdp.includes('b=AS:8000\r\n'), true);
  assert.equal(pc.offerCalls[1].length, 3);

  let cbAnswer;
  pc.createAnswer((d) => { cbAnswer = d; }, () => {});
  assert.equal(cbAnswer instanceof env.MockRTCSessionDescription, true);
  assert.equal(cbAnswer.sdp.includes('b=AS:8000\r\n'), true);

  const ansPromise = await pc.createAnswer();
  assert.equal(ansPromise instanceof env.MockRTCSessionDescription, true);
  assert.equal(ansPromise.sdp.includes('b=AS:8000\r\n'), true);
});

test('setRemoteDescription handles b=AS replacement/preservation, i= fallback, >256KB guard, single .sdp getter, and arguments forwarding', async () => {
  const env = createEnv();
  const pc = new env.window.RTCPeerConnection();

  // 1. Insert after i= when no c=
  const noCWithI = [
    'v=0',
    'm=video 9 UDP/TLS/RTP/SAVPF 96',
    'i=Game Stream',
    'a=rtpmap:96 VP9/90000',
    '',
  ].join('\r\n');
  const res1 = await pc.setRemoteDescription({ type: 'offer', sdp: noCWithI });
  assert.equal(res1, 'promise-ok');
  assert.equal(
    pc.remoteCalls[0][0].sdp,
    'v=0\r\nm=video 9 UDP/TLS/RTP/SAVPF 96\r\ni=Game Stream\r\nb=AS:8000\r\na=rtpmap:96 VP9/90000\r\n'
  );

  // 2. Replace b=AS:15000 and b=AS:0, preserve b=AS:4000, ignore m=audio b=AS:128
  const mixedBAs = [
    'v=0',
    'm=audio 9 UDP/TLS/RTP/SAVPF 111',
    'b=AS:128',
    'm=video 9 UDP/TLS/RTP/SAVPF 96',
    'c=IN IP4 0.0.0.0',
    'b=AS:15000',
    'm=video 9 UDP/TLS/RTP/SAVPF 97',
    'c=IN IP4 0.0.0.0',
    'b=AS:0',
    'm=video 9 UDP/TLS/RTP/SAVPF 98',
    'c=IN IP4 0.0.0.0',
    'b=AS:4000',
    '',
  ].join('\r\n');
  await pc.setRemoteDescription({ type: 'answer', sdp: mixedBAs });
  const patchedMixed = pc.remoteCalls[1][0].sdp;
  assert.equal(patchedMixed.includes('m=audio 9 UDP/TLS/RTP/SAVPF 111\r\nb=AS:128\r\n'), true);
  assert.equal(patchedMixed.includes('96\r\nc=IN IP4 0.0.0.0\r\nb=AS:8000\r\n'), true);
  assert.equal(patchedMixed.includes('97\r\nc=IN IP4 0.0.0.0\r\nb=AS:8000\r\n'), true);
  assert.equal(patchedMixed.includes('98\r\nc=IN IP4 0.0.0.0\r\nb=AS:4000\r\n'), true);

  // 3. Skip > 256 KB SDP untouched
  const hugePad = 'a=x:' + 'z'.repeat(262200) + '\r\n';
  const hugeSdp = 'v=0\r\nm=video 9 UDP/TLS/RTP/SAVPF 96\r\nc=IN IP4 0.0.0.0\r\n' + hugePad;
  await pc.setRemoteDescription({ type: 'offer', sdp: hugeSdp });
  assert.equal(pc.remoteCalls[2][0].sdp.includes('b=AS:8000'), false);

  // 4. Single .sdp getter read + callback forwarding of all arguments
  let sdpReads = 0;
  const getterDesc = {
    type: 'offer',
    get sdp() {
      sdpReads++;
      return 'v=0\r\nm=video 9 UDP/TLS/RTP/SAVPF 96\r\nc=IN IP4 0.0.0.0\r\n';
    },
  };
  let cbResult = null;
  const errCb = () => {};
  pc.setRemoteDescription(getterDesc, (v) => { cbResult = v; }, errCb);
  assert.equal(sdpReads, 1);
  assert.equal(cbResult, 'callback-ok');
  assert.equal(pc.remoteCalls[3][2], errCb);

  // 5. Fallback untouched on throwing getter & m=video with neither c= nor i= & prefer720p: false
  const throwingDesc = {
    type: 'offer',
    get sdp() {
      throw new Error('bad sdp');
    },
  };
  await pc.setRemoteDescription(throwingDesc);
  assert.equal(pc.remoteCalls[4][0], throwingDesc);

  await pc.setRemoteDescription({ type: 'offer', sdp: 'v=0\r\nm=video 9 UDP/TLS/RTP/SAVPF 96\r\na=mid:0\r\n' });
  assert.equal(
    pc.remoteCalls[5][0].sdp,
    'v=0\r\nm=video 9 UDP/TLS/RTP/SAVPF 96\r\nb=AS:8000\r\na=mid:0\r\n'
  );

  const envOff = createEnv({ cfg: { prefer720p: false, maxVideoBitrateKbps: 8000 } });
  const pcOff = new envOff.window.RTCPeerConnection();
  const offOffer = await pcOff.createOffer();
  assert.equal(offOffer.sdp.includes('b=AS:'), false);
});

test('AudioContext uses Reflect.construct, clones options without mutation, supports subclassing, and disables when prefer720p is false', () => {
  const env = createEnv({ cfg: { prefer720p: true, maxVideoBitrateKbps: 8000 } });

  const callerOpts = { latencyHint: 'interactive', sampleRate: 48000 };
  const ac1 = new env.window.AudioContext(callerOpts);
  assert.equal(ac1 instanceof env.window.AudioContext, true);
  assert.equal(ac1 instanceof env.MockAudioContext, true);
  assert.equal(callerOpts.latencyHint, 'interactive');
  assert.deepEqual({ ...ac1.receivedOptions }, { latencyHint: 'playback', sampleRate: 48000 });

  const acDefault = new env.window.AudioContext();
  assert.deepEqual({ ...acDefault.receivedOptions }, { latencyHint: 'playback' });

  const balancedOpts = { latencyHint: 'balanced' };
  const acBalanced = new env.window.AudioContext(balancedOpts);
  assert.equal(acBalanced.receivedOptions, balancedOpts);

  class CustomAC extends env.window.AudioContext {}
  const subAc = new CustomAC({ sampleRate: 44100 });
  assert.equal(subAc instanceof CustomAC, true);
  assert.equal(subAc instanceof env.window.AudioContext, true);
  assert.equal(subAc instanceof env.MockAudioContext, true);
  assert.deepEqual({ ...subAc.receivedOptions }, { sampleRate: 44100, latencyHint: 'playback' });

  // Disabled when prefer720p is false
  const envOff = createEnv({ cfg: { prefer720p: false, maxVideoBitrateKbps: 8000 } });
  const offOpts = { latencyHint: 'interactive' };
  const acOff = new envOff.window.AudioContext(offOpts);
  assert.equal(acOff.receivedOptions, offOpts);
  assert.equal(acOff.receivedOptions.latencyHint, 'interactive');
});

test('CSS is scoped and omnicast-stream-active toggles on playing/pause/ended only for videoWidth >= 640', () => {
  const env = createEnv();
  const css = env.dom.headChildren[0].textContent;

  assert.equal(css.includes('box-shadow'), false);
  assert.equal(css.includes('outline'), false);
  assert.equal(css.includes('html.omnicast-stream-active video'), true);
  assert.equal(css.includes('content-visibility: auto'), true);

  for (const evtName of ['playing', 'pause', 'emptied', 'ended']) {
    const regs = env.dom.listeners.get(evtName);
    assert.ok(regs && regs.length === 1 && regs[0].capture === true, `expected capture listener for ${evtName}`);
  }

  const smallVideo = { tagName: 'VIDEO', videoWidth: 320, paused: false, ended: false };
  const mainVideo = { tagName: 'VIDEO', videoWidth: 1280, paused: true, ended: false };
  env.dom.videos.push(smallVideo, mainVideo);

  // Small video does not trigger active class
  env.dom.document.dispatchEvent({ type: 'playing', target: smallVideo });
  assert.equal(env.dom.classSet.has('omnicast-stream-active'), false);

  // Main >= 640 video triggers active class
  mainVideo.paused = false;
  env.dom.document.dispatchEvent({ type: 'playing', target: mainVideo });
  assert.equal(env.dom.classSet.has('omnicast-stream-active'), true);

  // Small video pausing does not clear active class while main video is still active
  smallVideo.paused = true;
  env.dom.document.dispatchEvent({ type: 'pause', target: smallVideo });
  assert.equal(env.dom.classSet.has('omnicast-stream-active'), true);

  // Main video pausing clears active class
  mainVideo.paused = true;
  env.dom.document.dispatchEvent({ type: 'pause', target: mainVideo });
  assert.equal(env.dom.classSet.has('omnicast-stream-active'), false);

  // Resume and then ended clears active class
  mainVideo.paused = false;
  env.dom.document.dispatchEvent({ type: 'playing', target: mainVideo });
  assert.equal(env.dom.classSet.has('omnicast-stream-active'), true);

  mainVideo.ended = true;
  env.dom.document.dispatchEvent({ type: 'ended', target: mainVideo });
  assert.equal(env.dom.classSet.has('omnicast-stream-active'), false);
});

test('menu lite CSS injects without mutating html classList (safe for React SSR) and only in prefer720p mode', () => {
  const envLite = createEnv({ cfg: { prefer720p: true, maxVideoBitrateKbps: 8000 } });
  const cssLite = envLite.dom.headChildren[0].textContent;
  assert.equal(envLite.dom.classSet.size, 0);
  assert.equal(cssLite.includes('backdrop-filter: none !important'), true);
  assert.equal(cssLite.includes('scroll-behavior: auto !important'), true);
  assert.equal(cssLite.includes('will-change: auto !important'), true);
  assert.equal(cssLite.includes('content-visibility: auto'), true);
  assert.equal(cssLite.includes('transition-duration: 0.01ms !important'), true);
  assert.equal(cssLite.includes('animation-duration: 0.01ms !important'), true);
  assert.equal(cssLite.includes('box-shadow'), false);
  assert.equal(cssLite.includes('outline'), false);

  const envFull = createEnv({ cfg: { prefer720p: false, maxVideoBitrateKbps: 0 } });
  const cssFull = envFull.dom.headChildren[0].textContent;
  assert.equal(envFull.dom.classSet.size, 0);
  assert.equal(cssFull.includes('content-visibility: auto'), false);
  assert.equal(cssFull.includes('will-change: auto !important'), false);
});

test('downscales Xbox CDN catalog images to max 400px width in prefer720p mode without breaking other URLs', () => {
  const env = createEnv({ cfg: { prefer720p: true, maxVideoBitrateKbps: 8000 } });

  const img1 = new env.MockHTMLImageElement();
  img1.src = 'https://store-images.s-microsoft.com/image/apps.12345.uuid?w=1920&h=1080&q=90';
  assert.equal(img1.src, 'https://store-images.s-microsoft.com/image/apps.12345.uuid?w=400&h=225&q=75');
  assert.equal(img1.decoding, 'async');
  assert.equal(img1.loading, 'lazy');

  const img2 = new env.MockHTMLImageElement();
  img2.setAttribute('src', 'https://store-images.s-microsoft.com/image/apps.999');
  assert.equal(img2.attrs.src, 'https://store-images.s-microsoft.com/image/apps.999?w=400&q=75');

  const img3 = new env.MockHTMLImageElement();
  img3.src = 'https://images-eds-ssl.xboxlive.com/image?url=abc&w=200&h=200';
  assert.equal(img3.src, 'https://images-eds-ssl.xboxlive.com/image?url=abc&w=200&h=200');

  const nonCdn = new env.MockHTMLImageElement();
  nonCdn.src = 'https://example.com/banner.png?w=1200';
  assert.equal(nonCdn.src, 'https://example.com/banner.png?w=1200');

  const blobImg = new env.MockHTMLImageElement();
  blobImg.src = 'blob:https://play.xbox.com/123';
  assert.equal(blobImg.src, 'blob:https://play.xbox.com/123');

  // Disabled when prefer720p is false
  const envFull = createEnv({ cfg: { prefer720p: false, maxVideoBitrateKbps: 0 } });
  const imgFull = new envFull.MockHTMLImageElement();
  imgFull.src = 'https://store-images.s-microsoft.com/image/apps.12345.uuid?w=1920&h=1080&q=90';
  assert.equal(imgFull.src, 'https://store-images.s-microsoft.com/image/apps.12345.uuid?w=1920&h=1080&q=90');
});

test('suppresses catalog video trailers in prefer720p mode without blocking WebRTC or blob streams', async () => {
  const env = createEnv({ cfg: { prefer720p: true, maxVideoBitrateKbps: 8000 } });

  const makeVideo = (props) => Object.assign(new env.MockHTMLMediaElement(), {
    tagName: 'VIDEO',
    src: '',
    currentSrc: '',
    srcObject: null,
    preload: 'auto',
    paused: false,
    pauseCalled: false,
    pause() {
      this.paused = true;
      this.pauseCalled = true;
    },
  }, props);

  const trailer = makeVideo({ currentSrc: 'https://store-images.s-microsoft.com/trailer.mp4' });
  await trailer.play();
  assert.equal(trailer.pauseCalled, true);
  assert.equal(trailer.preload, 'none');
  assert.equal(env.nativePlayCalls.includes(trailer), false);

  const autoplayTrailer = makeVideo({ currentSrc: 'https://store-images.s-microsoft.com/autoplay.mp4', autoplay: true });
  env.dom.document.dispatchEvent({ type: 'play', target: autoplayTrailer });
  assert.equal(autoplayTrailer.pauseCalled, true);
  assert.equal(autoplayTrailer.autoplay, false);
  assert.equal(autoplayTrailer.preload, 'none');

  const webrtcStream = makeVideo({ srcObject: { id: 'stream-1' } });
  const resWebRtc = await webrtcStream.play();
  assert.equal(resWebRtc, 'native-play');
  assert.equal(webrtcStream.pauseCalled, false);
  assert.equal(env.nativePlayCalls.includes(webrtcStream), true);

  const blobStream = makeVideo({ currentSrc: 'blob:https://play.xbox.com/abc' });
  const resBlob = await blobStream.play();
  assert.equal(resBlob, 'native-play');
  assert.equal(blobStream.pauseCalled, false);
  assert.equal(env.nativePlayCalls.includes(blobStream), true);

  // Disabled when prefer720p is false
  const envFull = createEnv({ cfg: { prefer720p: false, maxVideoBitrateKbps: 0 } });
  const fullTrailer = Object.assign(new envFull.MockHTMLMediaElement(), {
    tagName: 'VIDEO',
    currentSrc: 'https://store-images.s-microsoft.com/trailer.mp4',
    srcObject: null,
    paused: false,
    pause() { this.paused = true; },
  });
  const resFull = await fullTrailer.play();
  assert.equal(resFull, 'native-play');
  assert.equal(envFull.nativePlayCalls.includes(fullTrailer), true);
});

(async () => {
  let passed = 0;
  for (const t of tests) {
    await t.fn();
    passed++;
    console.log(`PASS: ${t.name}`);
  }
  console.log(`\n${passed}/${tests.length} tests passed.`);
})().catch((err) => {
  console.error(err);
  process.exit(1);
});
