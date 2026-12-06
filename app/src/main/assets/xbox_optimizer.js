(() => {
  'use strict';

  const guard = Symbol.for('omnicast.xbox.optimizer');
  if (typeof window === 'undefined' || window[guard]) return;
  Object.defineProperty(window, guard, { value: true });

  const promiseThen = Promise.prototype.then;
  const arraySlice = Array.prototype.slice;
  const objectAssign = Object.assign;

  const rawCfg =
    typeof __omnicastCfg === 'object' && __omnicastCfg
      ? __omnicastCfg
      : { prefer720p: true, maxVideoBitrateKbps: 8000 };
  const cfg = objectAssign({ prefer720p: true, maxVideoBitrateKbps: 8000 }, rawCfg);

  const MAX_SDP_LENGTH = 262144;

  // 0 = VP9, 1 = H264 Constrained Baseline, 2 = H264 Main, 3 = other H264, 4 = other, 5 = rtx/red/ulpfec.
  function codecRank(codec) {
    const mime = String((codec && codec.mimeType) || '').toLowerCase();
    const slashIdx = mime.indexOf('/');
    const sub = slashIdx !== -1 ? mime.slice(slashIdx + 1) : mime;
    if (sub === 'rtx' || sub === 'red' || sub === 'ulpfec') return 5;
    if (sub === 'vp9') return 0;
    if (sub === 'h264') {
      const f = String((codec && codec.sdpFmtpLine) || '').toLowerCase();
      if (/profile-level-id=(?:42e0|42c0|4200)/.test(f)) return 1;
      if (/profile-level-id=(?:4d00|4d40)/.test(f)) return 2;
      return 3;
    }
    return 4;
  }

  function codecKey(codec) {
    return (
      String(codec.mimeType || '').toLowerCase() +
      '\0' +
      String(codec.sdpFmtpLine || '').toLowerCase()
    );
  }

  function sortVideoCodecs(codecs) {
    const buckets = [[], [], [], [], [], []];
    for (let i = 0; i < codecs.length; i++) {
      const codec = codecs[i];
      if (!codec) continue;
      buckets[codecRank(codec)].push(codec);
    }
    return [].concat(buckets[0], buckets[1], buckets[2], buckets[3], buckets[4], buckets[5]);
  }

  function applyVideoCodecPreferences(pc) {
    if (cfg.preferLowDelayCodecs === false) return;
    try {
      if (!pc || typeof pc.getTransceivers !== 'function') return;
      const transceivers = pc.getTransceivers();
      if (!Array.isArray(transceivers) || transceivers.length === 0) return;

      const Recv = window.RTCRtpReceiver;
      const Send = window.RTCRtpSender;
      if (!Recv || typeof Recv.getCapabilities !== 'function') return;
      const recvCaps = Recv.getCapabilities('video');
      if (!recvCaps || !Array.isArray(recvCaps.codecs) || recvCaps.codecs.length === 0) return;

      let intersectedCodecs = null;

      for (let i = 0; i < transceivers.length; i++) {
        const t = transceivers[i];
        if (!t || typeof t.setCodecPreferences !== 'function') continue;
        const recvKind = t.receiver && t.receiver.track && t.receiver.track.kind;
        const sendKind = t.sender && t.sender.track && t.sender.track.kind;
        if (recvKind !== 'video' && sendKind !== 'video') continue;

        let sourceCodecs;
        if (t.direction === 'recvonly') {
          sourceCodecs = recvCaps.codecs;
        } else {
          if (intersectedCodecs === null) {
            if (!Send || typeof Send.getCapabilities !== 'function') {
              intersectedCodecs = [];
            } else {
              const sendCaps = Send.getCapabilities('video');
              if (!sendCaps || !Array.isArray(sendCaps.codecs) || sendCaps.codecs.length === 0) {
                intersectedCodecs = [];
              } else {
                const senderKeys = new Set();
                for (let j = 0; j < sendCaps.codecs.length; j++) {
                  const sc = sendCaps.codecs[j];
                  if (sc && sc.mimeType) senderKeys.add(codecKey(sc));
                }
                intersectedCodecs = [];
                for (let j = 0; j < recvCaps.codecs.length; j++) {
                  const rc = recvCaps.codecs[j];
                  if (rc && rc.mimeType && senderKeys.has(codecKey(rc))) {
                    intersectedCodecs.push(rc);
                  }
                }
              }
            }
          }
          sourceCodecs = intersectedCodecs;
        }

        if (!sourceCodecs || sourceCodecs.length === 0) continue;
        const ordered = sortVideoCodecs(sourceCodecs);
        if (ordered.length > 0) {
          try {
            t.setCodecPreferences(ordered);
          } catch (_) {}
        }
      }
    } catch (_) {}
  }

  function capVideoSectionBandwidth(sec, capKbps) {
    const out = sec.slice();
    let hasBAs = false;
    let lastCLineIdx = -1;
    let lastILineIdx = 0;
    for (let i = 1; i < out.length; i++) {
      const line = out[i];
      if (line.startsWith('i=')) lastILineIdx = i;
      else if (line.startsWith('c=')) lastCLineIdx = i;
      const bMatch = /^b=AS:(-?\d+)/i.exec(line);
      if (bMatch) {
        hasBAs = true;
        const existing = parseInt(bMatch[1], 10);
        if (existing > capKbps || existing <= 0) {
          out[i] = 'b=AS:' + capKbps;
        }
      }
    }
    if (!hasBAs) {
      const insertAfter = lastCLineIdx !== -1 ? lastCLineIdx : lastILineIdx;
      out.splice(insertAfter + 1, 0, 'b=AS:' + capKbps);
    }
    return out;
  }

  function capVideoBandwidth(sdp, capKbps) {
    if (
      !cfg.prefer720p ||
      !(capKbps > 0) ||
      typeof sdp !== 'string' ||
      sdp.length === 0 ||
      sdp.length > MAX_SDP_LENGTH
    ) {
      return sdp;
    }
    try {
      const rawLines = sdp.split(/\r?\n/);
      const trailingEmpty = rawLines.length > 0 && rawLines[rawLines.length - 1] === '';
      if (trailingEmpty) rawLines.pop();

      const sections = [];
      let current = [];
      for (let i = 0; i < rawLines.length; i++) {
        const line = rawLines[i];
        if (line.startsWith('m=') && current.length > 0) {
          sections.push(current);
          current = [line];
        } else {
          current.push(line);
        }
      }
      if (current.length > 0) sections.push(current);

      const out = [];
      for (let i = 0; i < sections.length; i++) {
        const sec = sections[i];
        const processed = sec[0].startsWith('m=video ')
          ? capVideoSectionBandwidth(sec, capKbps)
          : sec;
        for (let j = 0; j < processed.length; j++) out.push(processed[j]);
      }

      return out.join('\r\n') + (trailingEmpty ? '\r\n' : '');
    } catch (_) {
      return sdp;
    }
  }

  function patchSessionDescription(desc) {
    if (!desc || typeof desc !== 'object') return desc;
    try {
      const sdp = desc.sdp;
      if (typeof sdp !== 'string') return desc;
      const capKbps = Number(cfg.maxVideoBitrateKbps) || 0;
      const nextSdp = capVideoBandwidth(sdp, capKbps);
      if (nextSdp === sdp) return desc;
      const init = { type: desc.type, sdp: nextSdp };
      const OrigDesc = window.RTCSessionDescription;
      return typeof OrigDesc === 'function' ? new OrigDesc(init) : init;
    } catch (_) {
      return desc;
    }
  }

  function chainPromise(res, fn) {
    if (res instanceof Promise) {
      return promiseThen.call(res, fn);
    }
    if (res && typeof res.then === 'function') {
      return res.then(fn);
    }
    return res;
  }

  function wrapSdpProducer(origFn, pc) {
    return function (arg0) {
      const self = this || pc;
      applyVideoCodecPreferences(self);
      if (typeof arg0 === 'function') {
        const args = arraySlice.call(arguments);
        args[0] = function (desc) {
          return arg0.call(this, patchSessionDescription(desc));
        };
        return origFn.apply(self, args);
      }
      const res = origFn.apply(self, arguments);
      return chainPromise(res, patchSessionDescription);
    };
  }

  function wrapRTCPeerConnection(OrigRTC) {
    if (typeof OrigRTC !== 'function') return OrigRTC;
    function RTCPeerConnection(rtcConfig, constraints) {
      const pc = new.target
        ? Reflect.construct(OrigRTC, arguments, new.target)
        : OrigRTC.apply(this, arguments);

      const origAddTransceiver = pc.addTransceiver;
      if (typeof origAddTransceiver === 'function') {
        pc.addTransceiver = function addTransceiver() {
          const self = this || pc;
          const transceiver = origAddTransceiver.apply(self, arguments);
          applyVideoCodecPreferences(self);
          return transceiver;
        };
      }

      const origCreateOffer = pc.createOffer;
      if (typeof origCreateOffer === 'function') {
        pc.createOffer = wrapSdpProducer(origCreateOffer, pc);
      }

      const origCreateAnswer = pc.createAnswer;
      if (typeof origCreateAnswer === 'function') {
        pc.createAnswer = wrapSdpProducer(origCreateAnswer, pc);
      }

      const origSetRemote = pc.setRemoteDescription;
      if (typeof origSetRemote === 'function') {
        pc.setRemoteDescription = function setRemoteDescription() {
          const self = this || pc;
          const args = arraySlice.call(arguments);
          if (args.length > 0) {
            args[0] = patchSessionDescription(args[0]);
          }
          if (typeof args[1] === 'function') {
            const origSuccess = args[1];
            args[1] = function () {
              applyVideoCodecPreferences(self);
              return origSuccess.apply(this, arguments);
            };
          }
          const res = origSetRemote.apply(self, args);
          return chainPromise(res, (val) => {
            applyVideoCodecPreferences(self);
            return val;
          });
        };
      }

      return pc;
    }

    RTCPeerConnection.prototype = OrigRTC.prototype;
    try {
      Object.setPrototypeOf(RTCPeerConnection, OrigRTC);
    } catch (_) {}
    return RTCPeerConnection;
  }

  const OrigRTC = window.RTCPeerConnection;
  const OrigWebkitRTC = window.webkitRTCPeerConnection;
  if (typeof OrigRTC === 'function') {
    const wrappedRTC = wrapRTCPeerConnection(OrigRTC);
    window.RTCPeerConnection = wrappedRTC;
    if (OrigWebkitRTC === OrigRTC) {
      window.webkitRTCPeerConnection = wrappedRTC;
    } else if (typeof OrigWebkitRTC === 'function') {
      window.webkitRTCPeerConnection = wrapRTCPeerConnection(OrigWebkitRTC);
    }
  } else if (typeof OrigWebkitRTC === 'function') {
    window.webkitRTCPeerConnection = wrapRTCPeerConnection(OrigWebkitRTC);
  }

  function wrapAudioContext(OrigAC) {
    if (typeof OrigAC !== 'function') return OrigAC;
    function AudioContext(options) {
      let nextOpts = options;
      if (cfg.prefer720p) {
        if (options === undefined || options === null) {
          nextOpts = { latencyHint: 'playback' };
        } else if (
          typeof options === 'object' &&
          (options.latencyHint === undefined || options.latencyHint === 'interactive')
        ) {
          nextOpts = objectAssign({}, options, { latencyHint: 'playback' });
        }
      }
      const target = new.target || AudioContext;
      if (nextOpts === undefined) {
        return Reflect.construct(OrigAC, [], target);
      }
      return Reflect.construct(OrigAC, [nextOpts], target);
    }
    AudioContext.prototype = OrigAC.prototype;
    try {
      Object.setPrototypeOf(AudioContext, OrigAC);
    } catch (_) {}
    return AudioContext;
  }

  if (cfg.prefer720p) {
    const OrigAC = window.AudioContext;
    const OrigWebkitAC = window.webkitAudioContext;
    if (typeof OrigAC === 'function') {
      const wrappedAC = wrapAudioContext(OrigAC);
      window.AudioContext = wrappedAC;
      if (OrigWebkitAC === OrigAC) {
        window.webkitAudioContext = wrappedAC;
      } else if (typeof OrigWebkitAC === 'function') {
        window.webkitAudioContext = wrapAudioContext(OrigWebkitAC);
      }
    } else if (typeof OrigWebkitAC === 'function') {
      window.webkitAudioContext = wrapAudioContext(OrigWebkitAC);
    }
  }

  const MAX_IMAGE_WIDTH = 400;
  const MAX_IMAGE_QUALITY = 75;
  const IMAGE_CDN_HOSTS = new Set([
    'store-images.s-microsoft.com',
    'store-images.microsoft.com',
    'images-eds-ssl.xboxlive.com',
    'compass-ssl.xboxlive.com',
  ]);

  function downscaleXboxImageUrl(rawUrl) {
    if (typeof rawUrl !== 'string' || !rawUrl.startsWith('https://')) return rawUrl;
    try {
      const u = new URL(rawUrl);
      if (!IMAGE_CDN_HOSTS.has(u.hostname.toLowerCase())) return rawUrl;
      const wParam = u.searchParams.get('w');
      const hParam = u.searchParams.get('h');
      const w = wParam !== null ? Number(wParam) : NaN;
      const h = hParam !== null ? Number(hParam) : NaN;
      if (Number.isFinite(w) && w > MAX_IMAGE_WIDTH) {
        u.searchParams.set('w', String(MAX_IMAGE_WIDTH));
        if (Number.isFinite(h) && h > 0) {
          u.searchParams.set('h', String(Math.max(1, Math.round(h * (MAX_IMAGE_WIDTH / w)))));
        }
        const q = Number(u.searchParams.get('q'));
        if (!Number.isFinite(q) || q > MAX_IMAGE_QUALITY) {
          u.searchParams.set('q', String(MAX_IMAGE_QUALITY));
        }
        return u.toString();
      }
      if (!u.searchParams.has('w') && !u.searchParams.has('h') && u.pathname.indexOf('/image') !== -1) {
        u.searchParams.set('w', String(MAX_IMAGE_WIDTH));
        u.searchParams.set('q', String(MAX_IMAGE_QUALITY));
        return u.toString();
      }
    } catch (_) {}
    return rawUrl;
  }

  function applyImageHints(img) {
    try {
      if (!img.decoding) img.decoding = 'async';
      if (!img.loading) img.loading = 'lazy';
    } catch (_) {}
  }

  if (cfg.prefer720p && typeof HTMLImageElement !== 'undefined' && HTMLImageElement.prototype) {
    const imgProto = HTMLImageElement.prototype;
    const srcDesc = Object.getOwnPropertyDescriptor(imgProto, 'src');
    if (srcDesc && typeof srcDesc.set === 'function') {
      Object.defineProperty(imgProto, 'src', {
        configurable: true,
        enumerable: srcDesc.enumerable,
        get: srcDesc.get,
        set(val) {
          applyImageHints(this);
          return srcDesc.set.call(this, downscaleXboxImageUrl(val));
        },
      });
    }
    if (typeof imgProto.setAttribute === 'function') {
      const origSetAttr = imgProto.setAttribute;
      imgProto.setAttribute = function setAttribute(name, value) {
        if (String(name).toLowerCase() === 'src') {
          applyImageHints(this);
          return origSetAttr.call(this, name, downscaleXboxImageUrl(value));
        }
        return origSetAttr.call(this, name, value);
      };
    }
  }

  const cssRules = [];
  if (cfg.prefer720p) {
    cssRules.push(
      'html, html * {',
      '  scroll-behavior: auto !important;',
      '  backdrop-filter: none !important;',
      '  -webkit-backdrop-filter: none !important;',
      '}',
      'html * {',
      '  animation-duration: 0.01ms !important;',
      '  animation-iteration-count: 1 !important;',
      '  transition-duration: 0.01ms !important;',
      '  will-change: auto !important;',
      '}',
      'html:not(.omnicast-stream-active) section,',
      'html:not(.omnicast-stream-active) [role="region"] {',
      '  content-visibility: auto;',
      '  contain-intrinsic-size: auto 320px;',
      '}'
    );
  }
  cssRules.push(
    'html.omnicast-stream-active video {',
    '  will-change: transform !important;',
    '  transform: translateZ(0);',
    '  object-fit: contain;',
    '}'
  );
  const CSS_TEXT = cssRules.join('\n');

  function downscaleExistingImages() {
    if (!cfg.prefer720p || typeof document === 'undefined' || typeof document.querySelectorAll !== 'function') return;
    try {
      const imgs = document.querySelectorAll('img[src]');
      for (let i = 0; i < imgs.length; i++) {
        const img = imgs[i];
        applyImageHints(img);
        const cur = img.getAttribute ? img.getAttribute('src') : img.src;
        const next = downscaleXboxImageUrl(cur);
        if (next !== cur) img.src = next;
      }
    } catch (_) {}
  }

  function injectCss() {
    if (typeof document === 'undefined') return true;
    const parent = document.head || document.documentElement;
    if (!parent) return false;
    if (!document.getElementById('omnicast-stream-css')) {
      const style = document.createElement('style');
      style.id = 'omnicast-stream-css';
      style.textContent = CSS_TEXT;
      parent.appendChild(style);
    }
    downscaleExistingImages();
    return true;
  }

  function isCatalogTrailerVideo(el) {
    if (!el || el.tagName !== 'VIDEO' || el.srcObject) return false;
    const src = String(el.currentSrc || el.src || '');
    return !src.startsWith('blob:');
  }

  if (
    cfg.prefer720p &&
    typeof HTMLMediaElement !== 'undefined' &&
    HTMLMediaElement.prototype &&
    typeof HTMLMediaElement.prototype.play === 'function'
  ) {
    const origPlay = HTMLMediaElement.prototype.play;
    HTMLMediaElement.prototype.play = function play() {
      if (isCatalogTrailerVideo(this)) {
        try {
          this.preload = 'none';
          if (typeof this.pause === 'function') this.pause();
        } catch (_) {}
        return Promise.resolve();
      }
      return origPlay.apply(this, arguments);
    };
  }

  function isActiveVideo(v) {
    return Boolean(v && v.videoWidth >= 640 && !v.ended && !v.paused);
  }

  if (typeof document !== 'undefined') {
    if (!injectCss()) {
      document.addEventListener('DOMContentLoaded', injectCss, { once: true });
    }

    const syncStreamState = (event) => {
      const target = event && event.target;
      if (!target || target.tagName !== 'VIDEO') return;
      const root = document.documentElement;
      if (!root) return;

      if (event.type === 'playing' && isActiveVideo(target)) {
        root.classList.add('omnicast-stream-active');
        return;
      }

      const videos = document.getElementsByTagName('video');
      let anyActive = false;
      for (let i = 0; i < videos.length; i++) {
        const v = videos[i];
        if ((event.type === 'playing' || v !== target) && isActiveVideo(v)) {
          anyActive = true;
          break;
        }
      }
      if (anyActive) {
        root.classList.add('omnicast-stream-active');
      } else {
        root.classList.remove('omnicast-stream-active');
      }
    };

    document.addEventListener('play', (event) => {
      const target = event && event.target;
      if (cfg.prefer720p && isCatalogTrailerVideo(target)) {
        try {
          target.autoplay = false;
          target.preload = 'none';
          if (typeof target.pause === 'function') target.pause();
        } catch (_) {}
      }
    }, true);
    document.addEventListener('playing', syncStreamState, true);
    document.addEventListener('pause', syncStreamState, true);
    document.addEventListener('emptied', syncStreamState, true);
    document.addEventListener('ended', syncStreamState, true);
  }
})();
