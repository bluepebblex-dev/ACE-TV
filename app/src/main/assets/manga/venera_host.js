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

class HtmlDocument {
    static _key = 0;
    key = 0;
    constructor(html) {
        this.key = HtmlDocument._key;
        HtmlDocument._key++;
        sendMessage({ method: 'html', function: 'parse', key: this.key, data: html });
    }
    querySelector(query) {
        let k = sendMessage({ method: 'html', function: 'querySelector', key: this.key, query: query });
        if (k == null) return null;
        return new HtmlElement(k, this.key);
    }
    querySelectorAll(query) {
        let ks = sendMessage({ method: 'html', function: 'querySelectorAll', key: this.key, query: query }) || [];
        return ks.map(k => new HtmlElement(k, this.key));
    }
    getElementById(id) {
        let k = sendMessage({ method: 'html', function: 'getElementById', key: this.key, id: id });
        if (k == null) return null;
        return new HtmlElement(k, this.key);
    }
    dispose() { sendMessage({ method: 'html', function: 'dispose', key: this.key }); }
}

class HtmlElement {
    key = 0;
    doc = 0;
    constructor(k, doc) { this.key = k; this.doc = doc; }
    get text() { return sendMessage({ method: 'html', function: 'getText', key: this.key, doc: this.doc }); }
    get attributes() { return sendMessage({ method: 'html', function: 'getAttributes', key: this.key, doc: this.doc }); }
    querySelector(query) {
        let k = sendMessage({ method: 'html', function: 'dom_querySelector', key: this.key, query: query, doc: this.doc });
        if (k == null) return null;
        return new HtmlElement(k, this.doc);
    }
    querySelectorAll(query) {
        let ks = sendMessage({ method: 'html', function: 'dom_querySelectorAll', key: this.key, query: query, doc: this.doc }) || [];
        return ks.map(k => new HtmlElement(k, this.doc));
    }
    get children() {
        let ks = sendMessage({ method: 'html', function: 'getChildren', key: this.key, doc: this.doc }) || [];
        return ks.map(k => new HtmlElement(k, this.doc));
    }
    get nodes() {
        let ks = sendMessage({ method: 'html', function: 'getNodes', key: this.key, doc: this.doc }) || [];
        return ks.map(k => new HtmlNode(k, this.doc));
    }
    get innerHTML() { return sendMessage({ method: 'html', function: 'getInnerHTML', key: this.key, doc: this.doc }); }
    get parent() {
        let k = sendMessage({ method: 'html', function: 'getParent', key: this.key, doc: this.doc });
        if (k == null) return null;
        return new HtmlElement(k, this.doc);
    }
    get classNames() { return sendMessage({ method: 'html', function: 'getClassNames', key: this.key, doc: this.doc }); }
    get id() { return sendMessage({ method: 'html', function: 'getId', key: this.key, doc: this.doc }); }
    get localName() { return sendMessage({ method: 'html', function: 'getLocalName', key: this.key, doc: this.doc }); }
    get previousElementSibling() {
        let k = sendMessage({ method: 'html', function: 'getPreviousSibling', key: this.key, doc: this.doc });
        if (k == null) return null;
        return new HtmlElement(k, this.doc);
    }
    get nextElementSibling() {
        let k = sendMessage({ method: 'html', function: 'getNextSibling', key: this.key, doc: this.doc });
        if (k == null) return null;
        return new HtmlElement(k, this.doc);
    }
}

class HtmlNode {
    key = 0;
    doc = 0;
    constructor(k, doc) { this.key = k; this.doc = doc; }
    get text() { return sendMessage({ method: 'html', function: 'node_text', key: this.key, doc: this.doc }); }
    get type() { return sendMessage({ method: 'html', function: 'node_type', key: this.key, doc: this.doc }); }
    toElement() {
        let k = sendMessage({ method: 'html', function: 'node_toElement', key: this.key, doc: this.doc });
        if (k == null) return null;
        return new HtmlElement(k, this.doc);
    }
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
