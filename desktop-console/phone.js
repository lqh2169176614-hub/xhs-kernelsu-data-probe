const $ = id => document.getElementById(id);
const CACHE_PREFIX = "xhs-phone-console-cache-v2:";
const IP_KEY = "xhs-phone-console-wifi-ip";
const PAIR_KEY = "xhs-phone-console-wifi-key";
const DEVICE_KEY = "xhs-phone-console-wifi-device";
let csrf = "";
let refreshing = false;
let actionBusy = false;
let lastLiveStatus = null;
let pairedIp = localStorage.getItem(IP_KEY) || "";
let pairedKey = localStorage.getItem(PAIR_KEY) || "";
let deviceId = localStorage.getItem(DEVICE_KEY) || "";

const esc = value => String(value ?? "").replace(/[&<>"']/g, char => ({
  "&": "&amp;", "<": "&lt;", ">": "&gt;", '"': "&quot;", "'": "&#39;"
})[char]);

function setMessage(text, error = false) {
  $("message").textContent = text;
  $("message").classList.toggle("error", error);
}

function localTime(ms) {
  if (!ms) return "—";
  const date = new Date(ms);
  return Number.isNaN(date.valueOf()) ? "—" : date.toLocaleString("zh-CN", {
    month: "2-digit", day: "2-digit", hour: "2-digit", minute: "2-digit", second: "2-digit"
  });
}

function cacheKey(id) { return CACHE_PREFIX + id; }

function readCache(id = deviceId) {
  if (!id) return null;
  try {
    const value = JSON.parse(localStorage.getItem(cacheKey(id)) || "null");
    return value && value.deviceId === id && value.snapshot ? value : null;
  } catch { return null; }
}

function saveCache(status, ip) {
  if (!status?.serial || !status.snapshot) return null;
  const cached = {
    deviceId: status.serial, model: status.model || "Android 手机", android: status.android || "",
    root: Boolean(status.root), xhsInstalled: Boolean(status.xhsInstalled),
    mainAppRunning: Boolean(status.mainAppRunning), moduleInstalled: Boolean(status.moduleInstalled),
    moduleEnabled: Boolean(status.moduleEnabled), moduleVersion: status.moduleVersion || "",
    appVersion: status.appVersion || "", reader: status.reader || { state: "unavailable" },
    readerConfig: status.readerConfig || null, snapshot: status.snapshot, lastSyncAt: Date.now(), ip
  };
  try {
    deviceId = status.serial;
    localStorage.setItem(cacheKey(deviceId), JSON.stringify(cached));
    localStorage.setItem(DEVICE_KEY, deviceId);
  } catch {
    setMessage("浏览器无法保存电脑快照；当前页面仍可查看，请检查本地存储空间。", true);
  }
  return cached;
}

function privateIpv4(value) {
  const parts = value.split(".");
  if (parts.length !== 4 || parts.some(part => !/^\d{1,3}$/.test(part) || Number(part) > 255)) return false;
  const [a, b] = parts.map(Number);
  return a === 10 || a === 172 && b >= 16 && b <= 31 || a === 192 && b === 168;
}

function hexBytes(hex) {
  if (!/^[a-f0-9]{64}$/i.test(hex)) throw Error("请输入手机 WebUI 显示的 64 位配对密钥");
  const bytes = new Uint8Array(32);
  for (let index = 0; index < bytes.length; index++) bytes[index] = parseInt(hex.slice(index * 2, index * 2 + 2), 16);
  return bytes;
}

function toBase64(bytes) {
  let binary = "";
  for (const byte of bytes) binary += String.fromCharCode(byte);
  return btoa(binary);
}

function fromBase64(value) {
  const binary = atob(value);
  return Uint8Array.from(binary, char => char.charCodeAt(0));
}

async function cryptoKey(secret) {
  return crypto.subtle.importKey("raw", hexBytes(secret), { name: "AES-GCM" }, false, ["encrypt", "decrypt"]);
}

async function deriveDeviceId(secret) {
  const digest = new Uint8Array(await crypto.subtle.digest("SHA-256", hexBytes(secret)));
  return "wifi-" + [...digest.slice(0, 8)].map(value => value.toString(16).padStart(2, "0")).join("");
}

async function encryptPayload(value, secret) {
  const key = await cryptoKey(secret);
  const nonce = crypto.getRandomValues(new Uint8Array(12));
  const bytes = new TextEncoder().encode(JSON.stringify(value));
  const ciphertext = await crypto.subtle.encrypt({ name: "AES-GCM", iv: nonce }, key, bytes);
  return { nonce: toBase64(nonce), ciphertext: toBase64(new Uint8Array(ciphertext)) };
}

async function decryptPayload(packet, secret) {
  if (!packet || typeof packet.nonce !== "string" || typeof packet.ciphertext !== "string") throw Error("手机返回的数据格式无效");
  const key = await cryptoKey(secret);
  const bytes = await crypto.subtle.decrypt({ name: "AES-GCM", iv: fromBase64(packet.nonce) }, key, fromBase64(packet.ciphertext));
  return JSON.parse(new TextDecoder().decode(bytes));
}

async function localRequest(url, options = {}) {
  const headers = { ...(options.headers || {}) };
  if (options.method === "POST") {
    headers["Content-Type"] = "application/json";
    headers["X-Local-Token"] = csrf;
  }
  const response = await fetch(url, { ...options, headers, cache: "no-store" });
  const data = await response.json();
  if (!response.ok) throw Error(data.error || "本地控制台请求失败");
  return data;
}

async function wifiExchange(action, ip = $("phone-ip").value.trim(), secret = $("pair-key").value.trim(), extra = {}) {
  if (!privateIpv4(ip)) throw Error("请输入手机 WebUI 显示的 10.x、172.16–31.x 或 192.168.x IPv4 地址");
  const requestId = [...crypto.getRandomValues(new Uint8Array(16))].map(value => value.toString(16).padStart(2, "0")).join("");
  const packet = await encryptPayload({ action, requestId, timestamp: Date.now(), ...extra }, secret);
  const response = await localRequest("/api/phone/wifi", {
    method: "POST", body: JSON.stringify({ ip, port: 39121, packet })
  });
  let result;
  try { result = await decryptPayload(response.packet, secret); }
  catch { throw Error("无法验证手机响应；请检查配对密钥或重新连接。明文互动数据未发送。"); }
  if (!result.ok) {
    const messages = {
      "authentication-failed": "配对密钥错误，或手机已重新生成密钥。",
      "select-note-in-phone-module-first": "请先在手机 KernelSU WebUI 选择并保存目标笔记。",
      "open-main-xiaohongshu-first": "请先在手机打开主账号小红书。",
      "invalid-scope-mode": "读取模式无效，请刷新后重试。",
      "reader-stop-timeout": "读取器正在停止，请稍后再切换模式。",
      "request-rejected": "手机拒绝了请求，请刷新页面后重试。"
    };
    throw Error(messages[result.error] || `手机操作失败：${result.error || "未知错误"}`);
  }
  if (result.requestId !== requestId) throw Error("手机响应与本次请求不匹配，请重新同步。");
  const expectedId = await deriveDeviceId(secret);
  if (result.data?.serial !== expectedId) throw Error("配对密钥与手机身份不匹配。");
  return result.data;
}

function renderEvents(snapshot) {
  const rows = snapshot?.events || [];
  const body = $("events");
  if (!rows.length) {
    body.innerHTML = '<tr><td colspan="7" class="empty">当前报告中没有互动记录</td></tr>';
    return;
  }
  body.innerHTML = rows.slice().sort((left, right) => (right.eventEpochMs || 0) - (left.eventEpochMs || 0)).map(item => {
    const kind = item.kind === "favorite" ? "收藏" : "点赞";
    const kindClass = item.kind === "favorite" ? "kind favorite" : "kind";
    const recordTag = item.isNew ? '<span class="new-tag">新增互动</span>' : '<span class="history-tag">历史基线</span>';
    return `<tr>
      <td><span class="event-name">${esc(item.nickname || "昵称未返回")}</span><span class="sub-id">${recordTag}${item.identityResolved ? " · 身份已解析" : ""}</span></td>
      <td>${esc(item.redId || "资料待解析")}</td><td><span class="${kindClass}">${kind}</span></td><td>${esc(item.noteId || "—")}</td>
      <td>${esc(item.isNew ? "新增" : "历史")}</td><td>${esc(localTime(item.eventEpochMs))}</td><td>${esc(item.actorId || "—")}</td>
    </tr>`;
  }).join("");
}

function scopeLabel(config) {
  return config?.scopeMode === "all" || config?.noteId === "*" ? "全部笔记" : "固定笔记";
}

function renderReport(snapshot, syncedAt, offline) {
  $("latest-count").textContent = snapshot?.latestEventCount ?? "—";
  $("new-count").textContent = snapshot?.newEventCount ?? "—";
  $("baseline-state").textContent = snapshot?.baselineEstablished ? "历史基线已建立" : snapshot ? "等待完整读取" : "尚无报告";
  $("note-id").textContent = snapshot?.noteId || "—";
  const stale = snapshot?.updatedEpochMs && Date.now() - snapshot.updatedEpochMs > 90000;
  const caption = snapshot
    ? `手机最近轮询 ${localTime(snapshot.updatedEpochMs)}${snapshot.status ? ` · ${snapshot.status}` : ""}${snapshot.pagesScanned !== undefined ? ` · 本轮 ${snapshot.notesScanned||0} 篇笔记 / ${snapshot.pagesScanned} 页` : ""}${stale ? " · 读取心跳超过 90 秒" : ""}`
    : "连接手机后读取最近一次报告";
  $("snapshot-caption").textContent = offline ? `${caption} · 电脑副本同步于 ${localTime(syncedAt)}` : caption;
  renderEvents(snapshot);
  $("export-report").disabled = !snapshot || !(snapshot.events || []).length;
}

function renderLiveStatus(status) {
  const worker = status.reader || {};
  const claimed = worker.state === "running";
  const fresh = claimed && Date.now() - (worker.updatedEpochMs || 0) < 15000;
  $("connection-pill").className = "connection-pill connected";
  $("connection-pill").querySelector("span").textContent = "Wi‑Fi 已连接";
  $("device-name").textContent = status.model || "Android 手机";
  $("device-details").textContent = `${status.android ? `Android ${status.android} · ` : ""}${status.serial}`;
  $("root-state").textContent = status.root ? "Root 已授权" : "未授权";
  $("module-details").textContent = status.moduleInstalled
    ? `模块 ${status.moduleVersion || "已安装"}${status.moduleEnabled ? " · 已启用" : " · 已停用"}` : "尚未安装模块";
  $("app-state").textContent = !status.xhsInstalled ? "未安装" : status.mainAppRunning ? "主 App 运行中" : "主 App 未运行";
  $("app-details").textContent = status.appVersion ? `小红书 ${status.appVersion} · 主账号进程` : "需要主 App 保持运行";
  $("reader-state").textContent = fresh ? "自动读取中" : claimed ? "读取心跳超时" : status.moduleInstalled ? "已停止" : "不可用";
  $("reader-details").textContent = status.moduleInstalled
    ? `模块 ${status.moduleVersion || "—"}${worker.updatedEpochMs ? ` · 心跳 ${localTime(worker.updatedEpochMs)}` : ""}` : "KernelSU 模块不可用";
  const config = status.readerConfig;
  $("scope-mode").value = config?.scopeMode === "all" ? "all" : "fixed";
  $("scope-mode").disabled = actionBusy || !config;
  $("scope-help").textContent = config
    ? config.scopeMode === "all" ? "全部模式读取当前账号所有笔记；首次切换会重新校准历史基线。" : "固定模式读取手机上已选的那篇笔记。"
    : "请先在手机读取并选择一篇笔记，再启动自动识别。";
  const ready = status.moduleInstalled && status.moduleEnabled && status.root;
  $("start-reader").disabled = actionBusy || claimed || !ready || !status.mainAppRunning;
  $("stop-reader").disabled = actionBusy || !claimed;
  $("apply-scope").disabled = actionBusy || !config || $("scope-mode").value === (config.scopeMode === "all" ? "all" : "fixed");
  renderReport(status.snapshot, Date.now(), false);
  if (status.error) setMessage(status.error, true);
  else if (status.snapshot?.error) setMessage(status.snapshot.error, true);
  else setMessage(status.readerMessage || "通过同一 Wi‑Fi 加密同步。手机可随时关掉电脑控制台，采集仍在手机本地运行。");
}

function renderCachedStatus(cached, message = "") {
  if (!cached) return false;
  lastLiveStatus = null;
  $("connection-pill").className = "connection-pill offline";
  $("connection-pill").querySelector("span").textContent = "手机暂不可达 · 显示上次同步";
  $("device-name").textContent = cached.model || "Android 手机";
  $("device-details").textContent = `${cached.ip || pairedIp || "本地 Wi‑Fi"} · 上次同步 ${localTime(cached.lastSyncAt)}`;
  $("root-state").textContent = cached.root ? "Root 已授权" : "未授权";
  $("module-details").textContent = cached.moduleInstalled
    ? `模块 ${cached.moduleVersion || "已安装"}${cached.moduleEnabled ? " · 已启用" : " · 已停用"}` : "尚未安装模块";
  $("app-state").textContent = !cached.xhsInstalled ? "未安装" : cached.mainAppRunning ? "上次同步时运行" : "上次同步时未运行";
  $("app-details").textContent = cached.appVersion ? `小红书 ${cached.appVersion} · 历史状态` : "这是断开前状态";
  const worker = cached.reader || {};
  $("reader-state").textContent = worker.state === "running" ? "上次同步时读取中" : worker.state === "error" ? "上次同步时异常" : "上次同步时已停止";
  $("reader-details").textContent = worker.updatedEpochMs ? `最后心跳 ${localTime(worker.updatedEpochMs)}` : "历史状态，不代表当前运行";
  $("scope-mode").value = cached.readerConfig?.scopeMode === "all" ? "all" : "fixed";
  $("scope-mode").disabled = true;$("apply-scope").disabled = true;
  $("scope-help").textContent = cached.readerConfig ? `${scopeLabel(cached.readerConfig)} · 上次同步状态` : "上次同步时尚未配置读取范围";
  $("start-reader").disabled = true;
  $("stop-reader").disabled = true;
  renderReport(cached.snapshot, cached.lastSyncAt, true);
  $("clear-cache").disabled = false;
  $("refresh-status").disabled = !pairedKey || !pairedIp;
  setMessage(message || "电脑暂时连不到手机。下面保留本机上次同步结果；检查 Wi‑Fi 后点击「立即同步」。");
  return true;
}

function renderDisconnected(message, error = false) {
  const cached = readCache();
  if (cached) {
    renderCachedStatus(cached, message || "电脑暂时连不到手机；下面保留上次同步结果。");
    if (error) $("connection-pill").classList.add("error");
    return;
  }
  $("connection-pill").className = "connection-pill " + (error ? "error" : "");
  $("connection-pill").querySelector("span").textContent = error ? "连接失败" : "尚未连接手机";
  $("device-name").textContent = "未连接";
  $("device-details").textContent = "等待本地 Wi‑Fi 配对";
  $("root-state").textContent = "—";$("module-details").textContent = "等待设备状态";
  $("app-state").textContent = "—";$("app-details").textContent = "需要主 App 保持运行";
  $("reader-state").textContent = "—";$("reader-details").textContent = "模块版本与读取心跳";
  $("scope-mode").disabled = true;$("apply-scope").disabled = true;$("scope-help").textContent = "连接手机后查看当前读取范围";
  $("start-reader").disabled = true;$("stop-reader").disabled = true;$("export-report").disabled = true;
  $("refresh-status").disabled = !pairedKey || !pairedIp;$("clear-cache").disabled = true;
  $("latest-count").textContent = "—";$("new-count").textContent = "—";$("baseline-state").textContent = "—";$("note-id").textContent = "—";
  $("snapshot-caption").textContent = "连接手机后读取最近一次报告";
  renderEvents(null);if(message)setMessage(message,error);
}

async function refreshStatus() {
  if (refreshing || !pairedIp || !pairedKey) return;
  refreshing = true;
  try {
    const status = await wifiExchange("status", pairedIp, pairedKey);
    if (deviceId && status.serial !== deviceId) throw Error("当前配对信息指向另一台手机，请重新配对。");
    deviceId = status.serial;
    localStorage.setItem(DEVICE_KEY, deviceId);
    lastLiveStatus = status;
    saveCache(status, pairedIp);
    $("phone-ip").value = pairedIp;$("pair-key").value = pairedKey;
    $("forget-phone").disabled = false;$("connect-wifi").disabled = false;$("refresh-status").disabled = false;
    renderLiveStatus(status);
  } catch (error) { renderDisconnected(error.message, true); }
  finally { refreshing = false; }
}

async function connectWifi() {
  if (actionBusy) return;
  const ip = $("phone-ip").value.trim();
  const secret = $("pair-key").value.trim();
  actionBusy = true;$("connect-wifi").disabled = true;
  try {
    const expected = await deriveDeviceId(secret);
    const status = await wifiExchange("status", ip, secret);
    if (status.serial !== expected) throw Error("配对密钥与手机身份不匹配。");
    pairedIp = ip;pairedKey = secret;deviceId = status.serial;
    localStorage.setItem(IP_KEY, pairedIp);localStorage.setItem(PAIR_KEY, pairedKey);localStorage.setItem(DEVICE_KEY, deviceId);
    lastLiveStatus = status;saveCache(status, pairedIp);
    $("forget-phone").disabled = false;$("refresh-status").disabled = false;
    renderLiveStatus(status);
  } catch (error) { renderDisconnected(error.message, true); }
  finally { actionBusy = false;$("connect-wifi").disabled = false; }
}

async function runAction(action, extra = {}) {
  if (actionBusy || !pairedIp || !pairedKey) return;
  actionBusy = true;$("start-reader").disabled = true;$("stop-reader").disabled = true;$("apply-scope").disabled = true;
  try {
    const status = await wifiExchange(action, pairedIp, pairedKey, extra);
    lastLiveStatus = status;saveCache(status, pairedIp);renderLiveStatus(status);
    if (status.message) setMessage(status.message);
  } catch (error) { setMessage(error.message, true); }
  finally { actionBusy = false;await refreshStatus(); }
}

function applyScope() {
  const scopeMode = $("scope-mode").value;
  const label = scopeMode === "all" ? "全部笔记" : "固定笔记";
  if (!confirm(`切换到「${label}」会停止并重启读取器；新范围会重新建立历史基线。继续吗？`)) return;
  runAction("set-scope", { scopeMode });
}

function exportReport() {
  const cached = readCache();
  const snapshot = lastLiveStatus?.serial === deviceId ? lastLiveStatus.snapshot : cached?.snapshot;
  if (!snapshot) return;
  const report = { format: "xhs-phone-console-snapshot/1", exportedAt: Date.now(), syncedAt: cached?.lastSyncAt || Date.now(),
    deviceId, scope: "最近 50 条手机端显示记录", snapshot };
  const blob = new Blob([JSON.stringify(report, null, 2)], { type: "application/json" });
  const url = URL.createObjectURL(blob);const link = document.createElement("a");
  link.href = url;link.download = `xhs-phone-snapshot-${new Date().toISOString().replace(/[:.]/g, "-")}.json`;
  link.click();URL.revokeObjectURL(url);
  setMessage("已下载电脑保存的最近 50 条快照。完整互动记录仍保存在手机。");
}

function forgetPairing() {
  if (!confirm("清除这台手机在本机浏览器保存的配对密钥和地址？手机服务不会停止。")) return;
  localStorage.removeItem(IP_KEY);localStorage.removeItem(PAIR_KEY);
  pairedIp = "";pairedKey = "";$("phone-ip").value = "";$("pair-key").value = "";
  $("forget-phone").disabled = true;$("refresh-status").disabled = true;
  const cached = readCache();
  if (cached) renderCachedStatus(cached, "已清除本机配对密钥；手机上的读取与记录未更改。");
  else renderDisconnected("已清除本机配对密钥；手机上的读取与记录未更改。");
}

function clearCache() {
  if (!deviceId || !confirm("清除这台手机保存在此电脑浏览器中的互动快照？手机上的完整数据不会删除。")) return;
  localStorage.removeItem(cacheKey(deviceId));lastLiveStatus = null;
  if (pairedKey && pairedIp) refreshStatus();else renderDisconnected("已清除电脑快照；手机数据未更改。");
}

$("connect-wifi").addEventListener("click", connectWifi);
$("refresh-status").addEventListener("click", refreshStatus);
$("start-reader").addEventListener("click", () => runAction("start"));
$("stop-reader").addEventListener("click", () => runAction("stop"));
$("apply-scope").addEventListener("click", applyScope);
$("export-report").addEventListener("click", exportReport);
$("forget-phone").addEventListener("click", forgetPairing);
$("clear-cache").addEventListener("click", clearCache);

(async () => {
  $("phone-ip").value = pairedIp;$("pair-key").value = pairedKey;
  $("forget-phone").disabled = !pairedKey;$("refresh-status").disabled = !pairedKey;
  try {
    const state = await localRequest("/api/state");csrf = state.csrf;
    $("connect-wifi").disabled = false;
    if (pairedIp && pairedKey) await refreshStatus();
    else if (!renderCachedStatus(readCache())) renderDisconnected();
  } catch (error) { $("connect-wifi").disabled = true;renderDisconnected(error.message, true); }
  setInterval(refreshStatus, 10000);
})();
