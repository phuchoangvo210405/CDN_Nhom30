/**
 * Khung WebSocket Client & Dashboard Loader (Phụ trách chính: Nguyễn Trọng Khánh).
 * Tự động kết nối ws://<host><context>/ws/cdn và tự reconnect khi mất kết nối.
 */

let currentUser = null;
const nodesMap = new Map();

async function initDashboard() {
    const meRes = await fetch("api/auth/me");
    if (!meRes.ok) {
        window.location.href = "login.html";
        return;
    }
    const meJson = await meRes.json();
    currentUser = meJson.data;
    document.getElementById("userInfo").textContent = `${currentUser.fullName} (${currentUser.role})`;

    if (currentUser.role === "VIEWER") {
        document.getElementById("uploadForm").style.display = "none";
    }

    document.getElementById("logoutBtn").addEventListener("click", async () => {
        await fetch("api/auth/logout", { method: "POST" });
        window.location.href = "login.html";
    });

    document.getElementById("uploadForm").addEventListener("submit", handleUpload);

    await Promise.all([loadNodes(), loadContents(), loadAlerts()]);
    connectWebSocket();
}

async function loadNodes() {
    const res = await fetch("api/nodes");
    const json = await res.json();
    if (!json.success) return;
    nodesMap.clear();
    json.data.forEach(n => nodesMap.set(n.nodeId, n));
    renderNodes();
}

function renderNodes() {
    const tbody = document.getElementById("nodesBody");
    tbody.innerHTML = "";
    nodesMap.forEach(n => {
        const badgeClass = n.status === "ONLINE" ? "badge-online" : "badge-offline";
        const tr = document.createElement("tr");
        tr.innerHTML = `
            <td>${n.nodeId}</td>
            <td>${n.nodeName}</td>
            <td>${n.regionCode || "-"}</td>
            <td><span class="badge ${badgeClass}">${n.status}</span></td>
            <td>${n.cpuUsage ?? "-"}</td>
            <td>${n.ramUsage ?? "-"}</td>
            <td>${n.bandwidthMbps ?? "-"}</td>
            <td>${n.latencyMs ?? "-"}</td>
        `;
        tbody.appendChild(tr);
    });
}

async function loadContents() {
    const res = await fetch("api/contents");
    const json = await res.json();
    if (!json.success) return;
    const tbody = document.getElementById("contentsBody");
    tbody.innerHTML = "";
    json.data.forEach(item => {
        const c = item.content;
        const canDistribute = currentUser && currentUser.role !== "VIEWER";
        const tr = document.createElement("tr");
        tr.innerHTML = `
            <td>${c.contentId}</td>
            <td>${c.fileName}</td>
            <td>v${c.version}</td>
            <td>${c.dynamic ? "Động (TTL " + c.ttlSeconds + "s)" : "Tĩnh"}</td>
            <td title="${c.checksumSha256}">${c.checksumSha256.substring(0, 12)}...</td>
            <td>${canDistribute ? `<button onclick="distribute(${c.contentId})">Phân phối</button>` : "-"}</td>
        `;
        tbody.appendChild(tr);
    });
}

async function handleUpload(e) {
    e.preventDefault();
    const formData = new FormData(e.target);
    const msgEl = document.getElementById("uploadMsg");
    msgEl.textContent = "Đang upload...";
    const res = await fetch("api/contents/upload", { method: "POST", body: formData });
    const json = await res.json();
    msgEl.textContent = json.success ? `Upload thành công: ${json.data.fileName} (v${json.data.version})` : (json.message || "Lỗi upload");
    if (json.success) {
        e.target.reset();
        loadContents();
    }
}

async function distribute(contentId) {
    const res = await fetch("api/contents/distribute", {
        method: "POST",
        headers: { "Content-Type": "application/json" },
        body: JSON.stringify({ contentId })
    });
    const json = await res.json();
    alert(json.success ? `Đang phân phối tới ${json.data.targetNodeCount} node ONLINE` : (json.message || "Lỗi phân phối"));
}

async function loadAlerts() {
    const res = await fetch("api/alerts?limit=15");
    const json = await res.json();
    if (!json.success) return;
    const ul = document.getElementById("alertsList");
    ul.innerHTML = "";
    json.data.forEach(a => prependAlert(a, false));
}

function prependAlert(a, toTop = true) {
    const ul = document.getElementById("alertsList");
    const li = document.createElement("li");
    li.textContent = `[${a.severity}] ${a.nodeName || ("Node #" + a.nodeId)}: ${a.message}`;
    if (toTop) {
        ul.prepend(li);
    } else {
        ul.appendChild(li);
    }
}

function connectWebSocket() {
    const proto = window.location.protocol === "https:" ? "wss:" : "ws:";
    const basePath = window.location.pathname.substring(0, window.location.pathname.lastIndexOf("/"));
    const wsUrl = `${proto}//${window.location.host}${basePath}/ws/cdn`;
    const badge = document.getElementById("wsBadge");

    const ws = new WebSocket(wsUrl);
    ws.onopen = () => {
        badge.textContent = "WS: Đã kết nối";
        badge.className = "badge badge-online";
    };
    ws.onmessage = (event) => {
        const msg = JSON.parse(event.data);
        if (msg.type === "METRIC_UPDATE") {
            const d = msg.data;
            const existing = nodesMap.get(d.nodeId) || { nodeId: d.nodeId, nodeName: d.nodeName };
            existing.status = d.status;
            existing.cpuUsage = d.cpu;
            existing.ramUsage = d.ram;
            existing.bandwidthMbps = d.bandwidth;
            existing.latencyMs = d.latency;
            nodesMap.set(d.nodeId, existing);
            renderNodes();
        } else if (msg.type === "NODE_STATUS") {
            const existing = nodesMap.get(msg.data.nodeId);
            if (existing) {
                existing.status = msg.data.status;
                renderNodes();
            }
        } else if (msg.type === "ALERT") {
            prependAlert(msg.data, true);
        } else if (msg.type === "SYNC_STATUS") {
            console.log("[SYNC_STATUS]", msg.data);
        }
    };
    ws.onclose = () => {
        badge.textContent = "WS: Mất kết nối (đang thử lại...)";
        badge.className = "badge badge-offline";
        setTimeout(connectWebSocket, 3000);
    };
}

initDashboard();
