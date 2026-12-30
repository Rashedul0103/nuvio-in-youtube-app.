package app.tubestream.extension.nuvio

import org.json.JSONObject

/**
 * Pure JavaScript compatibility prelude injected into every fresh QuickJS sandbox
 * before executing a Nuvio Local Plugin script.
 *
 * Provides Web-compatible globals commonly used by Nuvio scrapers:
 * - CommonJS `module.exports` / `exports` + safe `require()` (cheerio & crypto-js only)
 * - `fetch()` returning a Promise<Response> backed by the SSRF-hardened Kotlin OkHttp bridge
 * - `cheerio.load(html)` backed by the Jsoup bridge
 * - `CryptoJS` (MD5, SHA1, SHA256, HmacSHA1, HmacSHA256, enc.Utf8/Hex/Base64)
 * - `URL`, `URLSearchParams`, `atob`, `btoa`, `console`, `setTimeout`/`clearTimeout`
 */
internal object NuvioJsBootstrap {

    val PRELUDE: String = """
(function(global) {
    'use strict';

    global.global = global;
    global.window = global;
    global.self = global;

    // CommonJS module container
    var moduleObj = { exports: {} };
    global.module = moduleObj;
    global.exports = moduleObj.exports;

    // Console routed to bounded Kotlin log sink
    function formatArg(a) {
        if (a === undefined) return 'undefined';
        if (a === null) return 'null';
        if (typeof a === 'object') {
            try { return JSON.stringify(a); } catch (e) { return String(a); }
        }
        return String(a);
    }
    function logWithLevel(level, args) {
        try {
            var parts = [];
            for (var i = 0; i < args.length; i++) parts.push(formatArg(args[i]));
            __nuvioLog(level, parts.join(' '));
        } catch (e) {}
    }
    global.console = {
        log: function() { logWithLevel('D', arguments); },
        info: function() { logWithLevel('I', arguments); },
        warn: function() { logWithLevel('W', arguments); },
        error: function() { logWithLevel('E', arguments); },
        debug: function() { logWithLevel('D', arguments); }
    };

    // Base64 helpers backed by native Android/Java Base64
    global.btoa = function(input) {
        return __nuvioBase64Encode(String(input == null ? '' : input));
    };
    global.atob = function(input) {
        return __nuvioBase64Decode(String(input == null ? '' : input));
    };

    // Safe bounded timer shims (never keep background threads alive after close)
    var _timerSeq = 1;
    var _cancelledTimers = Object.create(null);
    global.setTimeout = function(fn, ms) {
        var id = _timerSeq++;
        var delayMs = Math.max(0, Math.min(Number(ms) || 0, 5000));
        var extraArgs = Array.prototype.slice.call(arguments, 2);
        __nuvioDelay(delayMs).then(function() {
            if (_cancelledTimers[id]) {
                delete _cancelledTimers[id];
                return;
            }
            if (typeof fn === 'function') {
                fn.apply(null, extraArgs);
            }
        });
        return id;
    };
    global.clearTimeout = function(id) {
        if (id != null) _cancelledTimers[id] = true;
    };

    // Minimal Headers implementation
    function Headers(init) {
        this._map = Object.create(null);
        if (!init) return;
        if (init instanceof Headers) {
            var keys = Object.keys(init._map);
            for (var i = 0; i < keys.length; i++) {
                this._map[keys[i]] = init._map[keys[i]];
            }
        } else if (Array.isArray(init)) {
            for (var j = 0; j < init.length; j++) {
                if (init[j] && init[j].length >= 2) this.set(init[j][0], init[j][1]);
            }
        } else if (typeof init === 'object') {
            var ok = Object.keys(init);
            for (var k = 0; k < ok.length; k++) this.set(ok[k], init[ok[k]]);
        }
    }
    Headers.prototype.get = function(name) {
        var key = String(name || '').toLowerCase();
        return Object.prototype.hasOwnProperty.call(this._map, key) ? this._map[key] : null;
    };
    Headers.prototype.has = function(name) {
        var key = String(name || '').toLowerCase();
        return Object.prototype.hasOwnProperty.call(this._map, key);
    };
    Headers.prototype.set = function(name, value) {
        this._map[String(name || '').toLowerCase()] = String(value == null ? '' : value);
    };
    Headers.prototype.append = function(name, value) {
        var key = String(name || '').toLowerCase();
        var v = String(value == null ? '' : value);
        this._map[key] = this._map[key] ? (this._map[key] + ', ' + v) : v;
    };
    Headers.prototype.forEach = function(cb, thisArg) {
        var keys = Object.keys(this._map);
        for (var i = 0; i < keys.length; i++) {
            cb.call(thisArg, this._map[keys[i]], keys[i], this);
        }
    };
    Headers.prototype.entries = function() {
        var keys = Object.keys(this._map);
        var out = [];
        for (var i = 0; i < keys.length; i++) out.push([keys[i], this._map[keys[i]]]);
        return out;
    };
    Headers.prototype.toObject = function() {
        var obj = {};
        var keys = Object.keys(this._map);
        for (var i = 0; i < keys.length; i++) obj[keys[i]] = this._map[keys[i]];
        return obj;
    };
    global.Headers = Headers;

    // Minimal Response wrapper
    function Response(data) {
        this.ok = !!data.ok;
        this.status = data.status || 0;
        this.statusText = data.statusText || '';
        this.url = data.url || '';
        this.headers = new Headers(data.headers || {});
        this._body = typeof data.body === 'string' ? data.body : '';
        this.bodyUsed = false;
    }
    Response.prototype.text = function() {
        this.bodyUsed = true;
        return Promise.resolve(this._body);
    };
    Response.prototype.json = function() {
        this.bodyUsed = true;
        try {
            return Promise.resolve(JSON.parse(this._body));
        } catch (err) {
            return Promise.reject(err);
        }
    };
    Response.prototype.clone = function() {
        return new Response({
            ok: this.ok,
            status: this.status,
            statusText: this.statusText,
            url: this.url,
            headers: this.headers.toObject(),
            body: this._body
        });
    };
    global.Response = Response;

    // Minimal AbortController / AbortSignal for fetch timeouts inside scrapers
    function AbortSignal() {
        this.aborted = false;
        this.reason = undefined;
        this._listeners = [];
    }
    AbortSignal.prototype.addEventListener = function(type, cb) {
        if (type === 'abort' && typeof cb === 'function') this._listeners.push(cb);
    };
    AbortSignal.prototype.removeEventListener = function(type, cb) {
        if (type !== 'abort') return;
        this._listeners = this._listeners.filter(function(fn) { return fn !== cb; });
    };
    AbortSignal.prototype._fireAbort = function(reason) {
        if (this.aborted) return;
        this.aborted = true;
        this.reason = reason !== undefined ? reason : new Error('Aborted');
        for (var i = 0; i < this._listeners.length; i++) {
            try { this._listeners[i]({ type: 'abort', target: this }); } catch (e) {}
        }
    };
    function AbortController() {
        this.signal = new AbortSignal();
    }
    AbortController.prototype.abort = function(reason) {
        this.signal._fireAbort(reason);
    };
    global.AbortSignal = AbortSignal;
    global.AbortController = AbortController;

    // Minimal UTF-8 TextEncoder / TextDecoder polyfills
    function TextEncoder() { this.encoding = 'utf-8'; }
    TextEncoder.prototype.encode = function(str) {
        var s = String(str == null ? '' : str);
        var encoded = unescape(encodeURIComponent(s));
        var out = new Uint8Array(encoded.length);
        for (var i = 0; i < encoded.length; i++) out[i] = encoded.charCodeAt(i);
        return out;
    };
    function TextDecoder() { this.encoding = 'utf-8'; }
    TextDecoder.prototype.decode = function(bytes) {
        if (!bytes) return '';
        var view = bytes instanceof Uint8Array ? bytes : new Uint8Array(bytes.buffer || bytes);
        var bin = '';
        for (var i = 0; i < view.length; i++) bin += String.fromCharCode(view[i]);
        try { return decodeURIComponent(escape(bin)); } catch (e) { return bin; }
    };
    global.TextEncoder = TextEncoder;
    global.TextDecoder = TextDecoder;

    // Global fetch() backed by SSRF-hardened Kotlin OkHttp bridge
    global.fetch = function(input, init) {
        var url = (typeof input === 'string') ? input : (input && input.url ? String(input.url) : String(input || ''));
        var opts = init || {};
        if (opts.signal && opts.signal.aborted) {
            return Promise.reject(opts.signal.reason || new Error('The operation was aborted.'));
        }
        var headersObj = {};
        if (opts.headers) {
            headersObj = new Headers(opts.headers).toObject();
        }
        var bodyStr = null;
        if (opts.body !== undefined && opts.body !== null) {
            bodyStr = (typeof opts.body === 'string') ? opts.body : String(opts.body);
        }
        var payload = JSON.stringify({
            method: opts.method || 'GET',
            headers: headersObj,
            body: bodyStr
        });
        return __nuvioFetch(url, payload).then(function(rawEnvelope) {
            if (opts.signal && opts.signal.aborted) {
                throw (opts.signal.reason || new Error('The operation was aborted.'));
            }
            var parsed = JSON.parse(rawEnvelope);
            return new Response(parsed);
        });
    };

    // Lightweight URLSearchParams
    function URLSearchParams(init) {
        this._pairs = [];
        if (!init) return;
        if (typeof init === 'string') {
            var s = init.charAt(0) === '?' ? init.slice(1) : init;
            if (!s) return;
            var parts = s.split('&');
            for (var i = 0; i < parts.length; i++) {
                if (!parts[i]) continue;
                var idx = parts[i].indexOf('=');
                if (idx >= 0) {
                    this._pairs.push([
                        decodeURIComponent(parts[i].slice(0, idx).replace(/\+/g, ' ')),
                        decodeURIComponent(parts[i].slice(idx + 1).replace(/\+/g, ' '))
                    ]);
                } else {
                    this._pairs.push([decodeURIComponent(parts[i].replace(/\+/g, ' ')), '']);
                }
            }
        } else if (Array.isArray(init)) {
            for (var j = 0; j < init.length; j++) {
                if (init[j] && init[j].length >= 2) this.append(init[j][0], init[j][1]);
            }
        } else if (typeof init === 'object') {
            var keys = Object.keys(init);
            for (var k = 0; k < keys.length; k++) this.append(keys[k], init[keys[k]]);
        }
    }
    URLSearchParams.prototype.append = function(k, v) {
        this._pairs.push([String(k), String(v == null ? '' : v)]);
    };
    URLSearchParams.prototype.set = function(k, v) {
        var key = String(k);
        var val = String(v == null ? '' : v);
        var replaced = false;
        var next = [];
        for (var i = 0; i < this._pairs.length; i++) {
            if (this._pairs[i][0] === key) {
                if (!replaced) { next.push([key, val]); replaced = true; }
            } else {
                next.push(this._pairs[i]);
            }
        }
        if (!replaced) next.push([key, val]);
        this._pairs = next;
    };
    URLSearchParams.prototype.get = function(k) {
        var key = String(k);
        for (var i = 0; i < this._pairs.length; i++) {
            if (this._pairs[i][0] === key) return this._pairs[i][1];
        }
        return null;
    };
    URLSearchParams.prototype.has = function(k) {
        return this.get(k) !== null;
    };
    URLSearchParams.prototype.delete = function(k) {
        var key = String(k);
        this._pairs = this._pairs.filter(function(p) { return p[0] !== key; });
    };
    URLSearchParams.prototype.toString = function() {
        var out = [];
        for (var i = 0; i < this._pairs.length; i++) {
            out.push(encodeURIComponent(this._pairs[i][0]) + '=' + encodeURIComponent(this._pairs[i][1]));
        }
        return out.join('&');
    };
    global.URLSearchParams = URLSearchParams;

    // Lightweight URL polyfill
    function URL(raw, base) {
        var full = String(raw || '');
        if (base && !/^[a-zA-Z][a-zA-Z0-9+.-]*:/.test(full)) {
            var b = String(base);
            if (full.indexOf('//') === 0) {
                var pm = b.match(/^([a-zA-Z][a-zA-Z0-9+.-]*:)/);
                full = (pm ? pm[1] : 'https:') + full;
            } else if (full.charAt(0) === '/') {
                var bm = b.match(/^(https?:\/\/[^\/?#]+)/i);
                full = (bm ? bm[1] : b.replace(/\/+$/, '')) + full;
            } else {
                full = b.replace(/[^\/]*$/, '') + full;
            }
        }
        var m = full.match(/^([a-zA-Z][a-zA-Z0-9+.-]*:)\/\/([^\/?#]*)([^?#]*)(\?[^#]*)?(#.*)?$/);
        if (!m) throw new TypeError('Invalid URL: ' + full);
        this.protocol = m[1].toLowerCase();
        this.host = m[2];
        var colon = this.host.lastIndexOf(':');
        this.hostname = colon >= 0 && this.host.indexOf(']') < 0 ? this.host.slice(0, colon) : this.host;
        this.port = colon >= 0 && this.host.indexOf(']') < 0 ? this.host.slice(colon + 1) : '';
        this.origin = this.protocol + '//' + this.host;
        this.pathname = m[3] || '/';
        this.search = m[4] || '';
        this.hash = m[5] || '';
        this.searchParams = new URLSearchParams(this.search);
        this.href = this.toString();
    }
    URL.prototype.toString = function() {
        var qs = this.searchParams ? this.searchParams.toString() : '';
        return this.origin + this.pathname + (qs ? ('?' + qs) : '') + this.hash;
    };
    global.URL = URL;

    // Cheerio wrapper backed by Jsoup bridge
    function parseIds(rawJson) {
        try {
            var arr = JSON.parse(rawJson || '[]');
            return Array.isArray(arr) ? arr : [];
        } catch (e) {
            return [];
        }
    }

    function createCheerioInstance(html) {
        var rootId = __nuvioCheerio.load(String(html == null ? '' : html));

        function Selection(ids) {
            this._ids = Array.isArray(ids) ? ids : [];
            this.length = this._ids.length;
            for (var i = 0; i < this._ids.length; i++) {
                this[i] = this._ids[i];
            }
        }
        Selection.prototype.each = function(cb) {
            for (var i = 0; i < this._ids.length; i++) {
                var ret = cb.call(this._ids[i], i, this._ids[i]);
                if (ret === false) break;
            }
            return this;
        };
        Selection.prototype.map = function(cb) {
            var out = [];
            for (var i = 0; i < this._ids.length; i++) {
                var v = cb.call(this._ids[i], i, this._ids[i]);
                if (v !== undefined && v !== null) out.push(v);
            }
            return { get: function() { return out; }, toArray: function() { return out; }, length: out.length };
        };
        Selection.prototype.toArray = function() {
            return this._ids.slice();
        };
        Selection.prototype.get = function(idx) {
            if (idx === undefined) return this._ids.slice();
            var i = idx < 0 ? (this._ids.length + idx) : idx;
            return this._ids[i];
        };
        Selection.prototype.eq = function(idx) {
            var i = idx < 0 ? (this._ids.length + idx) : idx;
            return new Selection(i >= 0 && i < this._ids.length ? [this._ids[i]] : []);
        };
        Selection.prototype.first = function() {
            return this.eq(0);
        };
        Selection.prototype.last = function() {
            return this.eq(this._ids.length - 1);
        };
        Selection.prototype.find = function(sel) {
            var found = [];
            for (var i = 0; i < this._ids.length; i++) {
                var sub = parseIds(__nuvioCheerio.find(this._ids[i], String(sel || '')));
                for (var j = 0; j < sub.length; j++) found.push(sub[j]);
            }
            return new Selection(found);
        };
        Selection.prototype.children = function() {
            var found = [];
            for (var i = 0; i < this._ids.length; i++) {
                var sub = parseIds(__nuvioCheerio.children(this._ids[i]));
                for (var j = 0; j < sub.length; j++) found.push(sub[j]);
            }
            return new Selection(found);
        };
        Selection.prototype.parent = function() {
            if (!this._ids.length) return new Selection([]);
            var pid = __nuvioCheerio.parent(this._ids[0]);
            return new Selection(pid > 0 ? [pid] : []);
        };
        Selection.prototype.closest = function(sel) {
            if (!this._ids.length) return new Selection([]);
            var cid = __nuvioCheerio.closest(this._ids[0], String(sel || ''));
            return new Selection(cid > 0 ? [cid] : []);
        };
        Selection.prototype.text = function() {
            var parts = [];
            for (var i = 0; i < this._ids.length; i++) {
                parts.push(__nuvioCheerio.text(this._ids[i]));
            }
            return parts.join('');
        };
        Selection.prototype.html = function() {
            if (!this._ids.length) return null;
            return __nuvioCheerio.html(this._ids[0]);
        };
        Selection.prototype.attr = function(name) {
            if (!this._ids.length) return undefined;
            var val = __nuvioCheerio.attr(this._ids[0], String(name || ''));
            return val === null ? undefined : val;
        };
        Selection.prototype.data = function(name) {
            return this.attr('data-' + String(name || ''));
        };
        Selection.prototype.hasClass = function(name) {
            if (!this._ids.length) return false;
            return !!__nuvioCheerio.hasClass(this._ids[0], String(name || ''));
        };
        Selection.prototype.filter = function(sel) {
            if (typeof sel === 'function') {
                var kept = [];
                for (var i = 0; i < this._ids.length; i++) {
                    if (sel.call(this._ids[i], i, this._ids[i])) kept.push(this._ids[i]);
                }
                return new Selection(kept);
            }
            return this;
        };

        function selectorFn(query) {
            if (typeof query === 'number') return new Selection([query]);
            if (query instanceof Selection) return query;
            if (!query) return new Selection([]);
            return new Selection(parseIds(__nuvioCheerio.select(rootId, String(query))));
        }
        selectorFn.html = function() {
            return __nuvioCheerio.html(rootId);
        };
        selectorFn.text = function() {
            return __nuvioCheerio.text(rootId);
        };
        selectorFn.root = function() {
            return new Selection([rootId]);
        };
        return selectorFn;
    }

    var cheerioShim = {
        load: createCheerioInstance
    };
    global.cheerio = cheerioShim;

    // Lightweight CryptoJS bridge backed by native MessageDigest / Mac
    function wrapHash(hex) {
        return {
            _hex: String(hex || ''),
            toString: function(encoder) {
                if (encoder && encoder._isBase64) {
                    return __nuvioCrypto.hexToBase64(this._hex);
                }
                return this._hex;
            }
        };
    }
    var cryptoShim = {
        MD5: function(msg) { return wrapHash(__nuvioCrypto.digest('MD5', String(msg == null ? '' : msg))); },
        SHA1: function(msg) { return wrapHash(__nuvioCrypto.digest('SHA-1', String(msg == null ? '' : msg))); },
        SHA256: function(msg) { return wrapHash(__nuvioCrypto.digest('SHA-256', String(msg == null ? '' : msg))); },
        HmacSHA1: function(msg, key) { return wrapHash(__nuvioCrypto.hmac('HmacSHA1', String(msg == null ? '' : msg), String(key == null ? '' : key))); },
        HmacSHA256: function(msg, key) { return wrapHash(__nuvioCrypto.hmac('HmacSHA256', String(msg == null ? '' : msg), String(key == null ? '' : key))); },
        enc: {
            Utf8: {
                _isUtf8: true,
                parse: function(s) { return String(s == null ? '' : s); },
                stringify: function(w) { return typeof w === 'string' ? w : (w && w._hex ? __nuvioCrypto.hexToUtf8(w._hex) : String(w || '')); }
            },
            Hex: {
                _isHex: true,
                parse: function(s) { return String(s == null ? '' : s); },
                stringify: function(w) { return typeof w === 'string' ? w : (w && w._hex ? w._hex : String(w || '')); }
            },
            Base64: {
                _isBase64: true,
                parse: function(s) { return __nuvioBase64Decode(String(s == null ? '' : s)); },
                stringify: function(w) { return typeof w === 'string' ? __nuvioBase64Encode(w) : (w && w._hex ? __nuvioCrypto.hexToBase64(w._hex) : ''); }
            }
        }
    };
    global.CryptoJS = cryptoShim;

    // Sandboxed require() exposing only safe built-in shims
    global.require = function(id) {
        var name = String(id || '').trim().toLowerCase();
        if (name === 'cheerio' || name === 'cheerio-without-node-native') return cheerioShim;
        if (name === 'crypto-js' || name === 'cryptojs') return cryptoShim;
        throw new Error('Blocked or unsupported module in TubeStream sandbox: ' + id);
    };
})(globalThis);
""".trimIndent()

    /**
     * Generates the trailing invocation snippet that calls the plugin's `getStreams`
     * entry point and serializes the resolved result into a JSON array string.
     */
    fun buildInvokeScript(
        tmdbId: String,
        mediaType: String,
        season: Int,
        episode: Int
    ): String {
        val safeTmdb = JSONObject.quote(tmdbId)
        val safeType = JSONObject.quote(mediaType)
        val safeSeason = if (mediaType == "movie") "null" else season.coerceAtLeast(1).toString()
        val safeEpisode = if (mediaType == "movie") "null" else episode.coerceAtLeast(1).toString()
        return """
await (async function() {
    var fn = null;
    if (typeof module !== 'undefined' && module.exports) {
        if (typeof module.exports.getStreams === 'function') {
            fn = module.exports.getStreams;
        } else if (module.exports.default && typeof module.exports.default.getStreams === 'function') {
            fn = module.exports.default.getStreams;
        } else if (typeof module.exports === 'function') {
            fn = module.exports;
        }
    }
    if (!fn && typeof exports !== 'undefined' && typeof exports.getStreams === 'function') {
        fn = exports.getStreams;
    }
    if (!fn && typeof getStreams === 'function') {
        fn = getStreams;
    }
    if (typeof fn !== 'function') {
        throw new Error('Plugin does not export getStreams(tmdbId, mediaType, season, episode).');
    }
    var result = await Promise.resolve(fn($safeTmdb, $safeType, $safeSeason, $safeEpisode));
    if (!Array.isArray(result)) {
        return '[]';
    }
    return JSON.stringify(result);
})();
""".trimIndent()
    }
}
