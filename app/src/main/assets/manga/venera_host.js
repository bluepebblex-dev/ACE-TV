/*
 * ACE TV Venera 插件宿主库
 * 与 Venera 官方 _venera_.js 的全局 API 保持语义一致，全部委托 Swift 侧 sendMessage 桥。
 * 同步能力走 __sync(method, payload)，异步能力（http / delay / compute）走 __async(...)。
 */
function __normalize(v) {
    if (v == null || typeof v !== 'object') return v;
    if (v instanceof Map) {
        let o = {};
        for (const [k, x] of v) o[String(k)] = __normalize(x);
        return o;
    }
    if (v instanceof Set) return Array.from(v).map(__normalize);
    if (ArrayBuffer.isView(v)) {
        return Array.from(new Uint8Array(v.buffer, v.byteOffset, v.byteLength));
    }
    if (v instanceof ArrayBuffer) return Array.from(new Uint8Array(v));
    if (Array.isArray(v)) return v.map(__normalize);
    let o = {};
    for (const k of Object.keys(v)) o[k] = __normalize(v[k]);
    return o;
}

function __async(method, payload) {
    return new Promise((resolve, reject) => {
        __resolveAsync(method, __normalize(payload), (value) => resolve(__normalize(value)), reject);
    });
}

let __asyncMethods = ['http', 'delay', 'compute'];

function sendMessage(message) {
    let m = __normalize(message);
    if (!m || !m.method) return null;
    if (__asyncMethods.includes(m.method)) return __async(m.method, m);
    return __sync(m.method, m);
}

function setTimeout(callback, delay) {
    return sendMessage({ method: 'delay', time: delay }).then(callback);
}

class _Timer {
    delay = 0;
    callback = () => {};
    status = false;
    constructor(delay, callback) { this.delay = delay; this.callback = callback; }
    run() { this.status = true; this._interval(); }
    _interval() {
        if (!this.status) return;
        this.callback();
        setTimeout(this._interval.bind(this), this.delay);
    }
    cancel() { this.status = false; }
}

function setInterval(callback, delay) {
    let timer = new _Timer(delay, callback);
    timer.run();
    return timer;
}

let Convert = {
    encodeUtf8: (str) => sendMessage({ method: 'convert', type: 'utf8', value: str, isEncode: true }),
    decodeUtf8: (value) => sendMessage({ method: 'convert', type: 'utf8', value: value, isEncode: false }),
    encodeGbk: (str) => sendMessage({ method: 'convert', type: 'gbk', value: str, isEncode: true }),
    decodeGbk: (value) => sendMessage({ method: 'convert', type: 'gbk', value: value, isEncode: false }),
    encodeBase64: (value) => sendMessage({ method: 'convert', type: 'base64', value: value, isEncode: true }),
    decodeBase64: (value) => sendMessage({ method: 'convert', type: 'base64', value: value, isEncode: false }),
    md5: (value) => sendMessage({ method: 'convert', type: 'md5', value: value, isEncode: true }),
    sha1: (value) => sendMessage({ method: 'convert', type: 'sha1', value: value, isEncode: true }),
    sha256: (value) => sendMessage({ method: 'convert', type: 'sha256', value: value, isEncode: true }),
    sha512: (value) => sendMessage({ method: 'convert', type: 'sha512', value: value, isEncode: true }),
    hmac: (key, value, hash) => sendMessage({ method: 'convert', type: 'hmac', value: value, key: key, hash: hash, isEncode: true }),
    hmacString: (key, value, hash) => sendMessage({ method: 'convert', type: 'hmac', value: value, key: key, hash: hash, isEncode: true, isString: true }),
    decryptAesEcb: (value, key) => sendMessage({ method: 'convert', type: 'aes-ecb', value: value, key: key, isEncode: false }),
    decryptAesCbc: (value, key, iv) => sendMessage({ method: 'convert', type: 'aes-cbc', value: value, key: key, iv: iv, isEncode: false }),
    decryptAesCfb: (value, key, blockSize) => sendMessage({ method: 'convert', type: 'aes-cfb', value: value, key: key, blockSize: blockSize, isEncode: false }),
    decryptAesOfb: (value, key, blockSize) => sendMessage({ method: 'convert', type: 'aes-ofb', value: value, key: key, blockSize: blockSize, isEncode: false }),
    decryptRsa: (value, key) => sendMessage({ method: 'convert', type: 'rsa', value: value, key: key, isEncode: false }),
    hexEncode: (bytes) => {
        const hexDigits = '0123456789abcdef';
        const view = new Uint8Array(bytes);
        let charCodes = new Uint8Array(view.length * 2);
        let j = 0;
        for (let i = 0; i < view.length; i++) {
            let byte = view[i];
            charCodes[j++] = hexDigits.charCodeAt((byte >> 4) & 0xF);
            charCodes[j++] = hexDigits.charCodeAt(byte & 0xF);
        }
        return String.fromCharCode(...charCodes);
    },
};

function createUuid() { return sendMessage({ method: 'uuid' }); }
function randomInt(min, max) { return sendMessage({ method: 'random', type: 'int', min: min, max: max }); }
function randomDouble(min, max) { return sendMessage({ method: 'random', type: 'double', min: min, max: max }); }

function Cookie({ name, value, domain }) {
    this.name = name;
    this.value = value;
    this.domain = domain;
}

let Network = {
    async fetchBytes(method, url, headers, data) {
        let result = await sendMessage({ method: 'http', http_method: method, bytes: true, url: url, headers: headers, data: data });
        if (result && result.error) throw result.error;
        return result;
    },
    async sendRequest(method, url, headers, data) {
        let result = await sendMessage({ method: 'http', http_method: method, url: url, headers: headers, data: data });
        if (result && result.error) throw result.error;
        return result;
    },
    async get(url, headers) { return this.sendRequest('GET', url, headers); },
    async post(url, headers, data) { return this.sendRequest('POST', url, headers, data); },
    async put(url, headers, data) { return this.sendRequest('PUT', url, headers, data); },
    async patch(url, headers, data) { return this.sendRequest('PATCH', url, headers, data); },
    async delete(url, headers) { return this.sendRequest('DELETE', url, headers); },
    setCookies(url, cookies) { return sendMessage({ method: 'cookie', function: 'set', url: url, cookies: cookies }); },
    getCookies(url) { return sendMessage({ method: 'cookie', function: 'get', url: url }); },
    deleteCookies(url) { return sendMessage({ method: 'cookie', function: 'delete', url: url }); },
};

async function fetch(url, options) {
    let method = 'GET';
    let headers = {};
    let data = null;
    if (options) {
        method = options.method || method;
        headers = options.headers || headers;
        data = options.body || data;
    }
    let result = await Network.fetchBytes(method, url, headers, data);
    return {
        ok: result.status >= 200 && result.status < 300,
        status: result.status,
        statusText: '',
        headers: result.headers,
        arrayBuffer: async () => result.body,
        text: async () => Convert.decodeUtf8(result.body),
        json: async () => JSON.parse(Convert.decodeUtf8(result.body)),
    };
}

/* ===== 轻量 HTML DOM + CSS 选择器：纯 JS 实现，不依赖宿主 html 桥（iOS/桌面/TV 通用） ===== */

let __HTML_VOID = { area: 1, base: 1, br: 1, col: 1, embed: 1, hr: 1, img: 1, input: 1, link: 1, meta: 1, param: 1, source: 1, track: 1, wbr: 1 };
let __HTML_RAW = { script: 1, style: 1 };
let __HTML_ENTITIES = {
    amp: '&', lt: '<', gt: '>', quot: '"', apos: "'", nbsp: '\u00a0',
    copy: '\u00a9', reg: '\u00ae', hellip: '\u2026', mdash: '\u2014', ndash: '\u2013',
    ldquo: '\u201c', rdquo: '\u201d', lsquo: '\u2018', rsquo: '\u2019',
    middot: '\u00b7', laquo: '\u00ab', raquo: '\u00bb', times: '\u00d7', divide: '\u00f7',
    yen: '\u00a5', euro: '\u20ac', pound: '\u00a3', deg: '\u00b0', plusmn: '\u00b1',
    bull: '\u2022', permil: '\u2030', larr: '\u2190', rarr: '\u2192', uarr: '\u2191',
    darr: '\u2193', harr: '\u2194', sect: '\u00a7', trade: '\u2122', szlig: '\u00df',
    aacute: '\u00e1', agrave: '\u00e0', eacute: '\u00e9', egrave: '\u00e8', ecirc: '\u00ea',
    iacute: '\u00ed', oacute: '\u00f3', uacute: '\u00fa', ntilde: '\u00f1', ccedil: '\u00e7',
    uml: '\u00a8', iexcl: '\u00a1', iquest: '\u00bf'
};

function __decodeEntities(s) {
    if (s.indexOf('&') < 0) return s;
    return s.replace(/&(#x[0-9a-fA-F]+|#[0-9]+|[a-zA-Z][a-zA-Z0-9]{1,31});/g, function (m, g) {
        if (g.charAt(0) === '#') {
            let code = (g.charAt(1) === 'x' || g.charAt(1) === 'X') ? parseInt(g.slice(2), 16) : parseInt(g.slice(1), 10);
            if (!code || code < 0 || code > 0x10FFFF) return m;
            try { return String.fromCodePoint(code); } catch (_) { return m; }
        }
        let v = __HTML_ENTITIES[g.toLowerCase()];
        return v === undefined ? m : v;
    });
}

function __domLabel(node) {
    if (!node) return '';
    if (node.nodeType === 3) return node.text;
    if (node.nodeType !== 1) return '#document';
    let s = '<' + node.tag;
    for (let i = 0; i < node.attrs.length; i++) {
        let a = node.attrs[i];
        if (a[0] === 'id' || a[0] === 'class') s += ' ' + a[0] + '="' + a[1] + '"';
    }
    return s + '>';
}

function __domEl(tag, attrs) {
    return { nodeType: 1, tag: tag, attrs: attrs || [], children: [], parent: null, text: '' };
}
function __domText(text) {
    return { nodeType: 3, tag: '', attrs: null, children: [], parent: null, text: text };
}
function __attr(el, name) {
    if (!el.attrs) return null;
    for (let i = 0; i < el.attrs.length; i++) if (el.attrs[i][0] === name) return el.attrs[i][1];
    return null;
}
function __textContent(node) {
    if (node.nodeType === 3) return node.text;
    let out = '';
    for (let i = 0; i < node.children.length; i++) out += __textContent(node.children[i]);
    return out;
}
function __escText(s) { return s.replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;'); }
function __escAttr(s) { return s.replace(/&/g, '&amp;').replace(/"/g, '&quot;').replace(/</g, '&lt;').replace(/>/g, '&gt;'); }
function __serialize(node) {
    if (node.nodeType === 3) return __escText(node.text);
    if (node.nodeType !== 1) {
        let s = '';
        for (let i = 0; i < node.children.length; i++) s += __serialize(node.children[i]);
        return s;
    }
    let out = '<' + node.tag;
    for (let i = 0; i < node.attrs.length; i++) out += ' ' + node.attrs[i][0] + '="' + __escAttr(node.attrs[i][1]) + '"';
    out += '>';
    if (__HTML_RAW[node.tag]) {
        for (let i = 0; i < node.children.length; i++) out += node.children[i].text;
    } else {
        for (let i = 0; i < node.children.length; i++) out += __serialize(node.children[i]);
    }
    return out + '</' + node.tag + '>';
}

function __parseHTML(html) {
    html = html == null ? '' : String(html);
    let root = { nodeType: 9, tag: '#document', attrs: [], children: [], parent: null, text: '' };
    let stack = [root];
    let n = html.length, i = 0, textStart = 0;
    let lower = null;
    function flushText(raw) {
        if (!raw) return;
        let cur = stack[stack.length - 1];
        let t = __HTML_RAW[cur.tag] ? raw : __decodeEntities(raw);
        let node = __domText(t);
        node.parent = cur;
        cur.children.push(node);
    }
    while (i < n) {
        let lt = html.indexOf('<', i);
        if (lt < 0) { flushText(html.slice(textStart)); break; }
        if (lt > textStart) flushText(html.slice(textStart, lt));
        i = lt;
        if (html.startsWith('<!--', i)) {
            let end = html.indexOf('-->', i + 4);
            i = end < 0 ? n : end + 3;
            textStart = i; continue;
        }
        if (html.startsWith('<![CDATA[', i)) {
            let end = html.indexOf(']]>', i + 9);
            flushText(end < 0 ? html.slice(i + 9) : html.slice(i + 9, end));
            i = end < 0 ? n : end + 3;
            textStart = i; continue;
        }
        if (html.startsWith('<!', i) || html.startsWith('<?', i)) {
            let end = html.indexOf('>', i);
            i = end < 0 ? n : end + 1;
            textStart = i; continue;
        }
        if (html.charAt(i + 1) === '/') {
            let end = html.indexOf('>', i);
            let name = (end < 0 ? html.slice(i + 2) : html.slice(i + 2, end)).trim().split(/\s+/)[0].toLowerCase();
            for (let s = stack.length - 1; s >= 1; s--) {
                if (stack[s].tag === name) { stack.length = s; break; }
            }
            i = end < 0 ? n : end + 1;
            textStart = i; continue;
        }
        let nameStart = i + 1, j = nameStart;
        while (j < n && /[a-zA-Z0-9:_-]/.test(html.charAt(j))) j++;
        let tag = html.slice(nameStart, j).toLowerCase();
        if (!tag) {
            // 孤立的 '<'（如 "a < b"）按文本处理
            flushText('<');
            i = i + 1; textStart = i; continue;
        }
        let attrs = [], selfClose = false, k = j;
        while (k < n) {
            while (k < n && /\s/.test(html.charAt(k))) k++;
            if (k >= n) break;
            let ch = html.charAt(k);
            if (ch === '>') { k++; break; }
            if (ch === '/') {
                if (html.charAt(k + 1) === '>') { selfClose = true; k += 2; break; }
                k++; continue;
            }
            let as = k;
            while (k < n && !/[\s=>\/]/.test(html.charAt(k))) k++;
            let an = html.slice(as, k).toLowerCase();
            if (!an) { k++; continue; }
            while (k < n && /\s/.test(html.charAt(k))) k++;
            let av = '';
            if (html.charAt(k) === '=') {
                k++;
                while (k < n && /\s/.test(html.charAt(k))) k++;
                let q = html.charAt(k);
                if (q === '"' || q === "'") {
                    k++;
                    let vs = k;
                    let endq = html.indexOf(q, k);
                    if (endq < 0) { av = html.slice(vs); k = n; } else { av = html.slice(vs, endq); k = endq + 1; }
                } else {
                    let vs = k;
                    while (k < n && !/[\s>]/.test(html.charAt(k))) k++;
                    av = html.slice(vs, k);
                }
            }
            attrs.push([an, __decodeEntities(av)]);
        }
        i = k;
        // HTML 常见的隐式闭合（不严格的源码）
        if (stack.length > 1) {
            let top = stack[stack.length - 1], t = top.tag;
            if (tag === 'li' && t === 'li') stack.pop();
            else if ((tag === 'dt' || tag === 'dd') && (t === 'dt' || t === 'dd')) stack.pop();
            else if (t === 'p' && ['p', 'div', 'ul', 'ol', 'table', 'h1', 'h2', 'h3', 'h4', 'h5', 'h6', 'section', 'article', 'header', 'footer', 'blockquote', 'pre', 'form', 'hr'].indexOf(tag) >= 0) stack.pop();
            else if ((tag === 'td' || tag === 'th') && (t === 'td' || t === 'th')) stack.pop();
            else if (tag === 'tr') {
                while (stack.length > 1 && ['tr', 'td', 'th'].indexOf(stack[stack.length - 1].tag) >= 0) stack.pop();
            } else if (tag === 'option' && t === 'option') stack.pop();
            else if ((tag === 'thead' || tag === 'tbody' || tag === 'tfoot') && ['thead', 'tbody', 'tfoot', 'tr', 'td', 'th'].indexOf(t) >= 0) {
                while (stack.length > 1 && ['thead', 'tbody', 'tfoot', 'tr', 'td', 'th'].indexOf(stack[stack.length - 1].tag) >= 0) stack.pop();
            }
        }
        let el = __domEl(tag, attrs);
        let parent = stack[stack.length - 1];
        el.parent = parent;
        parent.children.push(el);
        if (__HTML_RAW[tag]) {
            lower = lower || html.toLowerCase();
            let close = '</' + tag;
            let ci = lower.indexOf(close, i);
            let rawEnd = ci < 0 ? n : ci;
            let raw = html.slice(i, rawEnd);
            if (raw) {
                let tn = __domText(raw);
                tn.parent = el;
                el.children.push(tn);
            }
            if (ci < 0) i = n;
            else { let gt = html.indexOf('>', ci); i = gt < 0 ? n : gt + 1; }
            textStart = i; continue;
        }
        if (!selfClose && !__HTML_VOID[tag]) stack.push(el);
        textStart = i;
    }
    return root;
}

// ---- CSS 选择器解析（支持 tag / #id / .class / [attr] / [attr=v] / ^= $= *= ~= / 后代 / > / 逗号 / :nth-child / :not） ----

let __selectorCache = new Map();

function __findClose(s, start, open, close) {
    let depth = 0, quote = '';
    for (let i = start; i < s.length; i++) {
        let ch = s.charAt(i);
        if (quote) { if (ch === quote) quote = ''; continue; }
        if (ch === '"' || ch === "'") { quote = ch; continue; }
        if (ch === open) depth++;
        else if (ch === close) { depth--; if (depth === 0) return i; }
    }
    return s.length;
}

function __splitTop(s, sep) {
    let out = [], buf = '', depth = 0, quote = '';
    for (let i = 0; i < s.length; i++) {
        let ch = s.charAt(i);
        if (quote) { buf += ch; if (ch === quote) quote = ''; continue; }
        if (ch === '"' || ch === "'") { quote = ch; buf += ch; continue; }
        if (ch === '[' || ch === '(') depth++;
        else if (ch === ']' || ch === ')') depth = Math.max(0, depth - 1);
        if (ch === sep && depth === 0) { out.push(buf); buf = ''; }
        else buf += ch;
    }
    out.push(buf);
    return out;
}

function __parseComplex(s) {
    s = (s || '').trim();
    let steps = [];
    let i = 0, len = s.length;
    while (i < len) {
        let comp = { tag: '', id: '', classes: [], attrs: [], pseudos: [] };
        let ts = i;
        while (i < len && /[a-zA-Z0-9_*-]/.test(s.charAt(i))) i++;
        if (i > ts) comp.tag = s.slice(ts, i).toLowerCase();
        while (i < len) {
            let ch = s.charAt(i);
            if (ch === '.') {
                i++;
                let a = i;
                while (i < len && /[A-Za-z0-9_-]/.test(s.charAt(i))) i++;
                if (i > a) comp.classes.push(s.slice(a, i));
            } else if (ch === '#') {
                i++;
                let a = i;
                while (i < len && /[A-Za-z0-9_:-]/.test(s.charAt(i))) i++;
                if (i > a) comp.id = s.slice(a, i);
            } else if (ch === '[') {
                let end = __findClose(s, i, '[', ']');
                let inner = s.slice(i + 1, end).trim();
                i = end + 1;
                let m = inner.match(/^([^\s=~^$*|]+)\s*(?:([~^$*|]?=)\s*(.+))?$/);
                if (m) {
                    let val = m[3] ? m[3].trim() : '';
                    if (val) {
                        let q = val.charAt(0);
                        if ((q === '"' || q === "'") && val.charAt(val.length - 1) === q) val = val.slice(1, -1);
                    }
                    comp.attrs.push({ name: m[1].toLowerCase(), op: m[2] || '', value: val });
                }
            } else if (ch === ':') {
                i++;
                let a = i;
                while (i < len && /[A-Za-z-]/.test(s.charAt(i))) i++;
                let pname = s.slice(a, i).toLowerCase();
                let arg = '';
                if (s.charAt(i) === '(') {
                    let end = __findClose(s, i, '(', ')');
                    arg = s.slice(i + 1, end).trim();
                    i = end + 1;
                }
                comp.pseudos.push({ name: pname, arg: arg });
            } else break;
        }
        if (!comp.tag && !comp.id && !comp.classes.length && !comp.attrs.length && !comp.pseudos.length) {
            i++; continue;
        }
        steps.push({ combinator: '', compound: comp });
        let ws = false;
        while (i < len && /\s/.test(s.charAt(i))) { i++; ws = true; }
        if (i >= len) break;
        let comb = ws ? ' ' : '';
        if (s.charAt(i) === '>') {
            comb = '>';
            i++;
            while (i < len && /\s/.test(s.charAt(i))) i++;
        }
        steps[steps.length - 1].combinator = comb;
    }
    return steps;
}

function __parseSelectors(sel) {
    sel = (sel || '').trim();
    let cached = __selectorCache.get(sel);
    if (cached) return cached;
    let groups = [];
    for (let part of __splitTop(sel, ',')) {
        let steps = __parseComplex(part);
        if (steps.length) groups.push(steps);
    }
    __selectorCache.set(sel, groups);
    return groups;
}

function __elemIndex(el) {
    let p = el.parent;
    if (!p) return 1;
    let idx = 0;
    for (let i = 0; i < p.children.length; i++) {
        let c = p.children[i];
        if (c.nodeType === 1) {
            idx++;
            if (c === el) return idx;
        }
    }
    return 1;
}
function __elemCount(el) {
    let p = el.parent;
    if (!p) return 1;
    let n = 0;
    for (let i = 0; i < p.children.length; i++) if (p.children[i].nodeType === 1) n++;
    return n;
}
function __matchPseudo(el, name, arg) {
    if (name === 'first-child') return __elemIndex(el) === 1;
    if (name === 'last-child') return __elemIndex(el) === __elemCount(el);
    if (name === 'empty') return el.children.length === 0;
    if (name === 'nth-child' || name === 'nth-last-child') {
        let idx = name === 'nth-child' ? __elemIndex(el) : (__elemCount(el) - __elemIndex(el) + 1);
        let a = arg.toLowerCase().replace(/\s+/g, '');
        if (a === 'odd') return idx % 2 === 1;
        if (a === 'even') return idx % 2 === 0;
        let m = a.match(/^([+-]?\d*)n([+-]\d+)?$/);
        if (m) {
            let mul = m[1] === '' || m[1] === '+' ? 1 : (m[1] === '-' ? -1 : parseInt(m[1], 10));
            let add = m[2] ? parseInt(m[2], 10) : 0;
            if (mul === 0) return idx === add;
            let diff = idx - add;
            return diff % mul === 0 && diff / mul >= 0;
        }
        let n = parseInt(a, 10);
        return !isNaN(n) && idx === n;
    }
    if (name === 'not') {
        let steps = __parseComplex(arg || '');
        return !(steps.length === 1 && __matchesCompound(el, steps[0].compound));
    }
    return true; // 未知伪类不误杀
}
function __matchesCompound(el, c) {
    if (c.tag && c.tag !== '*' && el.tag !== c.tag) return false;
    if (c.id && __attr(el, 'id') !== c.id) return false;
    if (c.classes.length) {
        let cls = (__attr(el, 'class') || '').split(/\s+/);
        for (let i = 0; i < c.classes.length; i++) if (cls.indexOf(c.classes[i]) < 0) return false;
    }
    for (let i = 0; i < c.attrs.length; i++) {
        let a = c.attrs[i], v = __attr(el, a.name);
        if (v === null) return false;
        if (a.op === '=' && v !== a.value) return false;
        else if (a.op === '^=' && v.indexOf(a.value) !== 0) return false;
        else if (a.op === '$=' && v.slice(-a.value.length) !== a.value) return false;
        else if (a.op === '*=' && v.indexOf(a.value) < 0) return false;
        else if (a.op === '~=' && v.split(/\s+/).indexOf(a.value) < 0) return false;
        else if (a.op === '|=' && v !== a.value && v.indexOf(a.value + '-') !== 0) return false;
    }
    for (let i = 0; i < c.pseudos.length; i++) {
        let p = c.pseudos[i];
        if (!__matchPseudo(el, p.name, p.arg)) return false;
    }
    return true;
}
function __matchesChain(el, steps, idx) {
    if (!el || el.nodeType !== 1) return false;
    if (!__matchesCompound(el, steps[idx].compound)) return false;
    if (idx === 0) return true;
    let comb = steps[idx - 1].combinator || ' ';
    if (comb === '>') {
        let p = el.parent;
        return p && p.nodeType === 1 ? __matchesChain(p, steps, idx - 1) : false;
    }
    let p = el.parent;
    while (p && p.nodeType === 1) {
        if (__matchesChain(p, steps, idx - 1)) return true;
        p = p.parent;
    }
    return false;
}
function __queryAll(root, selector) {
    let groups = __parseSelectors(selector);
    let out = [], seen = new Set();
    if (!groups.length) return out;
    function walk(node) {
        for (let i = 0; i < node.children.length; i++) {
            let c = node.children[i];
            if (c.nodeType !== 1) continue;
            for (let g = 0; g < groups.length; g++) {
                if (__matchesChain(c, groups[g], groups[g].length - 1)) {
                    if (!seen.has(c)) { seen.add(c); out.push(c); }
                    break;
                }
            }
            walk(c);
        }
    }
    walk(root);
    return out;
}
function __findById(root, id) {
    for (let i = 0; i < root.children.length; i++) {
        let c = root.children[i];
        if (c.nodeType !== 1) continue;
        if (__attr(c, 'id') === id) return c;
        let r = __findById(c, id);
        if (r) return r;
    }
    return null;
}

class HtmlDocument {
    constructor(html) {
        this.__root = __parseHTML(html);
    }
    querySelector(query) {
        let els = __queryAll(this.__root, query);
        return els.length ? new HtmlElement(els[0]) : null;
    }
    querySelectorAll(query) {
        return __queryAll(this.__root, query).map(e => new HtmlElement(e));
    }
    getElementById(id) {
        let found = __findById(this.__root, id);
        return found ? new HtmlElement(found) : null;
    }
    dispose() {}
}

class HtmlElement {
    constructor(node) { this.__node = node; }
    get text() { return __textContent(this.__node); }
    get attributes() {
        let o = {};
        let attrs = this.__node.attrs || [];
        for (let i = 0; i < attrs.length; i++) {
            if (!(attrs[i][0] in o)) o[attrs[i][0]] = attrs[i][1];
        }
        return o;
    }
    querySelector(query) {
        let els = __queryAll(this.__node, query);
        return els.length ? new HtmlElement(els[0]) : null;
    }
    querySelectorAll(query) {
        return __queryAll(this.__node, query).map(e => new HtmlElement(e));
    }
    get children() {
        let out = [];
        let cs = this.__node.children;
        for (let i = 0; i < cs.length; i++) if (cs[i].nodeType === 1) out.push(new HtmlElement(cs[i]));
        return out;
    }
    get nodes() {
        let out = [];
        let cs = this.__node.children;
        for (let i = 0; i < cs.length; i++) out.push(new HtmlNode(cs[i]));
        return out;
    }
    get innerHTML() {
        let out = '';
        let cs = this.__node.children;
        for (let i = 0; i < cs.length; i++) out += __serialize(cs[i]);
        return out;
    }
    get parent() {
        let p = this.__node.parent;
        return p && p.nodeType === 1 ? new HtmlElement(p) : null;
    }
    get classNames() {
        let c = __attr(this.__node, 'class');
        return c ? c.split(/\s+/).filter(x => x) : [];
    }
    get id() { return __attr(this.__node, 'id') || ''; }
    get localName() { return this.__node.tag; }
    get previousElementSibling() {
        let p = this.__node.parent;
        if (!p) return null;
        let prev = null;
        for (let i = 0; i < p.children.length; i++) {
            let c = p.children[i];
            if (c === this.__node) return prev ? new HtmlElement(prev) : null;
            if (c.nodeType === 1) prev = c;
        }
        return null;
    }
    get nextElementSibling() {
        let p = this.__node.parent;
        if (!p) return null;
        let found = false;
        for (let i = 0; i < p.children.length; i++) {
            let c = p.children[i];
            if (found && c.nodeType === 1) return new HtmlElement(c);
            if (c === this.__node) found = true;
        }
        return null;
    }
}

class HtmlNode {
    constructor(node) { this.__node = node; }
    get text() { return this.__node.nodeType === 3 ? this.__node.text : __textContent(this.__node); }
    get type() { return this.__node.nodeType === 3 ? 3 : 1; }
    toElement() { return this.__node.nodeType === 1 ? new HtmlElement(this.__node) : null; }
}

function log(level, title, content) { sendMessage({ method: 'log', level: level, title: title, content: content }); }
let console = {
    log: (content) => log('info', 'JS Console', content),
    warn: (content) => log('warning', 'JS Console', content),
    error: (content) => log('error', 'JS Console', content),
};

function Comic({ id, title, subtitle, subTitle, cover, tags, description, maxPage, language, favoriteId, stars }) {
    this.id = id;
    this.title = title;
    this.subtitle = subtitle;
    this.subTitle = subTitle;
    this.cover = cover;
    this.tags = tags;
    this.description = description;
    this.maxPage = maxPage;
    this.language = language;
    this.favoriteId = favoriteId;
    this.stars = stars;
}

function ComicDetails({ title, subtitle, subTitle, cover, description, tags, chapters, isFavorite, subId, thumbnails, recommend, commentCount, likesCount, isLiked, uploader, updateTime, uploadTime, url, stars, maxPage, comments }) {
    this.title = title;
    this.subtitle = subtitle ?? subTitle;
    this.cover = cover;
    this.description = description;
    this.tags = tags;
    this.chapters = chapters;
    this.isFavorite = isFavorite;
    this.subId = subId;
    this.thumbnails = thumbnails;
    this.recommend = recommend;
    this.commentCount = commentCount;
    this.likesCount = likesCount;
    this.isLiked = isLiked;
    this.uploader = uploader;
    this.updateTime = updateTime;
    this.uploadTime = uploadTime;
    this.url = url;
    this.stars = stars;
    this.maxPage = maxPage;
    this.comments = comments;
}

function Comment({ userName, avatar, content, time, replyCount, id, isLiked, score, voteStatus }) {
    this.userName = userName;
    this.avatar = avatar;
    this.content = content;
    this.time = time;
    this.replyCount = replyCount;
    this.id = id;
    this.isLiked = isLiked;
    this.score = score;
    this.voteStatus = voteStatus;
}

function ImageLoadingConfig({ url, method, data, headers, onResponse, modifyImage, onLoadFailed }) {
    this.url = url;
    this.method = method;
    this.data = data;
    this.headers = headers;
    this.onResponse = onResponse;
    this.modifyImage = modifyImage;
    this.onLoadFailed = onLoadFailed;
}

class ComicSource {
    name = "";
    key = "";
    version = "";
    minAppVersion = "";
    url = "";
    loadData(dataKey) { return sendMessage({ method: 'load_data', key: this.key, data_key: dataKey }); }
    loadSetting(key) {
        let v = sendMessage({ method: 'load_setting', key: this.key, setting_key: key });
        // 真实 Venera 宿主在用户未覆盖设置时返回插件 settings[key].default；
        // 不回退会导致 apiUrl 拼成 https://undefined/...（被误判为源站 DNS 不可达）。
        if (v == null) {
            let s = this.settings || (this.constructor && this.constructor.settings) || {};
            let item = s[key];
            // 插件可能在运行时把 settings[key] 从 {default: ...} 直接覆盖为标量
            // （如 copy_manga.refreshAppApi 写 this.settings.base_url = "api.xxx"）
            if (item && typeof item === 'object' && 'default' in item) v = item.default;
            else if (typeof item === 'string' || typeof item === 'number' || typeof item === 'boolean') v = item;
        }
        return v == null ? null : v;
    }
    saveData(dataKey, data) { return sendMessage({ method: 'save_data', key: this.key, data_key: dataKey, data: data }); }
    deleteData(dataKey) { return sendMessage({ method: 'delete_data', key: this.key, data_key: dataKey }); }
    get isLogged() { return sendMessage({ method: 'isLogged', key: this.key }); }
    translation = {};
    translate(key) { let locale = APP.locale; return this.translation[locale]?.[key] ?? key; }
    init() { }
    static sources = {}
}

class Image {
    key = 0;
    constructor(key) { this.key = key; }
    copyRange(x, y, width, height) { return null; }
    copyAndRotate90() { return null; }
    fillImageAt(x, y, image) { }
    fillImageRangeAt(x, y, image, srcX, srcY, width, height) { }
    get width() { return 0; }
    get height() { return 0; }
    static empty(width, height) { return new Image(0); }
}

let UI = {
    showMessage: (message) => sendMessage({ method: 'UI', function: 'showMessage', message: message }),
    showDialog: () => Promise.resolve(),
    launchUrl: (url) => sendMessage({ method: 'UI', function: 'launchUrl', url: url }),
    showLoading: () => 0,
    cancelLoading: () => {},
    showInputDialog: () => Promise.resolve(null),
    showSelectDialog: () => Promise.resolve(null),
};

let APP = {
    get version() { return '1.0'; },
    get locale() { return sendMessage({ method: 'getLocale' }); },
    get platform() { return sendMessage({ method: 'getPlatform' }); }
};

function setClipboard(text) { return sendMessage({ method: 'setClipboard', text: text }); }
function getClipboard() { return sendMessage({ method: 'getClipboard' }); }
function compute(func, ...args) { return sendMessage({ method: 'compute', function: func, args: args }); }
