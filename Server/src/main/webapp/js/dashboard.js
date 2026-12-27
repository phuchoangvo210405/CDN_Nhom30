/**
 * Bộ điều khiển chính của Dashboard CDN Nhóm 30 (Phụ trách chính: Nguyễn Trọng Khánh).
 * Kết nối đầy đủ REST API (/api/*), WebSocket realtime (/ws/cdn) và Chart.js.
 */
(function () {
    "use strict";

    const state = {
        user: null,
        regions: [],
        nodes: new Map(),
        contents: [],
        alerts: [],
        users: [],
        regionTraffic: [],
        report: {
            totalRequests: 0,
            cacheHits: 0,
            cacheMisses: 0,
            hitRatePercent: 0,
            totalBytesSent: 0,
            avgHitLatencyMs: 0,
            avgMissLatencyMs: 0,
            topContents: []
        },
        liveLogs: [],
        liveLogCounter: 0,
        serverIp: null,
        reportRefreshTimer: null
    };

    const charts = new window.CdnChartsManager();
    const wsClient = new window.CdnWebSocketClient();

    // ==================== Utilities ====================
    function escapeHtml(str) {
        if (str === null || str === undefined) return "";
        return String(str)
            .replace(/&/g, "&amp;")
            .replace(/</g, "&lt;")
            .replace(/>/g, "&gt;")
            .replace(/"/g, "&quot;")
            .replace(/'/g, "&#39;");
    }

    function formatBytes(bytes) {
        const num = Number(bytes) || 0;
        if (num < 1024) return `${num} B`;
        const units = ["KB", "MB", "GB", "TB"];
        let val = num / 1024;
        let idx = 0;
        while (val >= 1024 && idx < units.length - 1) {
            val /= 1024;
            idx += 1;
        }
        return `${val.toFixed(2)} ${units[idx]}`;
    }

    function formatNumber(val, decimals = 1) {
        if (val === null || val === undefined || Number.isNaN(Number(val))) return "-";
        return Number(val).toFixed(decimals);
    }

    function formatTime(val) {
        if (!val) return "-";
        if (typeof val === "number") {
            return new Date(val).toLocaleString("vi-VN", { hour12: false });
        }
        return String(val);
    }

    function getMetricColor(percent) {
        if (percent >= 90) return "#dc2626";
        if (percent >= 70) return "#f59e0b";
        return "#2563eb";
    }

    function showToast(title, message, variant = "primary") {
        const container = document.getElementById("toastContainer");
        if (!container) return;

        const colorMap = {
            danger: "text-bg-danger",
            warning: "text-bg-warning",
            success: "text-bg-success",
            info: "text-bg-info",
            primary: "text-bg-primary"
        };
        const cls = colorMap[variant] || "text-bg-dark";

        const toastEl = document.createElement("div");
        toastEl.className = `toast align-items-center ${cls} border-0 shadow`;
        toastEl.setAttribute("role", "alert");
        toastEl.innerHTML = `
            <div class="d-flex">
                <div class="toast-body small">
                    <div class="fw-bold">${escapeHtml(title)}</div>
                    <div>${escapeHtml(message)}</div>
                </div>
                <button type="button" class="btn-close btn-close-white me-2 m-auto" data-bs-dismiss="toast"></button>
            </div>
        `;
        container.appendChild(toastEl);

        if (window.bootstrap && window.bootstrap.Toast) {
            const toast = new window.bootstrap.Toast(toastEl, { delay: 4500 });
            toast.show();
            toastEl.addEventListener("hidden.bs.toast", () => toastEl.remove());
        } else {
            toastEl.classList.add("show");
            setTimeout(() => toastEl.remove(), 4500);
        }
    }

    async function apiFetch(url, options = {}) {
        const res = await fetch(url, options);
        if (res.status === 401) {
            window.location.href = "login.html";
            throw new Error("Phiên đăng nhập đã hết hạn");
        }
        const json = await res.json().catch(() => ({ success: false, message: "Phản hồi không hợp lệ" }));
        return { ok: res.ok, status: res.status, json };
    }

    // ==================== Init & RBAC ====================
    async function initDashboard() {
        try {
            const { ok, json } = await apiFetch("api/auth/me");
            if (!ok || !json.success || !json.data) {
                window.location.href = "login.html";
                return;
            }
            state.user = json.data;
        } catch (err) {
            window.location.href = "login.html";
            return;
        }

        applyUserAndRbac();
        charts.init();
        bindEvents();

        const initialTasks = [
            loadRegions(),
            loadNodes(),
            loadContents(),
            loadAlerts(),
            loadReportSummary(),
            loadTrafficByRegion()
        ];
        if (isAdmin()) {
            initialTasks.push(loadUsers());
        }
        await Promise.all(initialTasks);

        // Nạp sẵn lịch sử biểu đồ từ DB cho các node ngay khi mới mở trang
        await preloadInitialMetricHistory();

        setupWebSocket();
    }

    function applyUserAndRbac() {
        const u = state.user;
        document.getElementById("userInfo").textContent = u.fullName || u.username;
        const roleBadge = document.getElementById("userRoleBadge");
        roleBadge.textContent = u.role;
        roleBadge.className = `role-badge role-${u.role}`;

        const admin = u.role === "ADMIN";
        const viewer = u.role === "VIEWER";

        // Chỉ ADMIN mới được thêm / xóa Edge Node và quản lý tài khoản
        const addNodeBtn = document.getElementById("btnOpenAddNode");
        if (addNodeBtn) {
            addNodeBtn.classList.toggle("d-none", !admin);
        }
        const usersTabItem = document.getElementById("tab-users-item");
        if (usersTabItem) {
            usersTabItem.classList.toggle("d-none", !admin);
        }

        // VIEWER không được upload / phân phối / xóa nội dung
        const uploadCard = document.getElementById("uploadCard");
        if (uploadCard) {
            uploadCard.classList.toggle("d-none", viewer);
        }
    }

    function canModifyContentOrAlerts() {
        return state.user && (state.user.role === "ADMIN" || state.user.role === "OPERATOR");
    }

    function isAdmin() {
        return state.user && state.user.role === "ADMIN";
    }

    // ==================== Event Bindings ====================
    function bindEvents() {
        document.getElementById("logoutBtn").addEventListener("click", async () => {
            wsClient.disconnect();
            await fetch("api/auth/logout", { method: "POST" });
            window.location.href = "login.html";
        });

        document.getElementById("alertBellBtn").addEventListener("click", () => {
            const tabEl = document.getElementById("tab-alerts");
            if (tabEl && window.bootstrap) {
                new window.bootstrap.Tab(tabEl).show();
            }
        });

        document.querySelectorAll('#dashboardTabs button[data-bs-toggle="tab"]').forEach((tabBtn) => {
            tabBtn.addEventListener("shown.bs.tab", () => {
                charts.resizeAll();
            });
        });

        // Bộ lọc nguồn biểu đồ -> tự nạp lịch sử từ GET /api/reports/metrics?nodeId=...
        document.getElementById("chartNodeFilter").addEventListener("change", async (e) => {
            const key = e.target.value;
            charts.setSelectedNode(key);
            if (key === "ALL") {
                await preloadClusterHistory();
            } else {
                await loadMetricHistoryForNode(Number(key));
            }
        });

        document.getElementById("btnReloadHistory").addEventListener("click", async () => {
            const key = document.getElementById("chartNodeFilter").value;
            if (key === "ALL") {
                await preloadClusterHistory();
            } else {
                await loadMetricHistoryForNode(Number(key));
            }
            showToast("Lịch sử biểu đồ", "Đã nạp lại lịch sử hiệu suất gần nhất từ CSDL", "info");
        });

        document.getElementById("btnClearCharts").addEventListener("click", () => {
            charts.clearMetricHistory();
            showToast("Biểu đồ", "Đã xóa lịch sử chuỗi biểu đồ trên màn hình", "info");
        });

        document.getElementById("btnRefreshNodes").addEventListener("click", () => loadNodes());
        document.getElementById("nodeStatusFilter").addEventListener("change", () => renderNodes());

        // Upload & Contents
        document.getElementById("uploadForm").addEventListener("submit", handleUpload);
        document.getElementById("btnRefreshContents").addEventListener("click", () => loadContents());

        // Alerts
        document.getElementById("alertFilterStatus").addEventListener("change", () => renderAlerts());
        document.getElementById("alertFilterSeverity").addEventListener("change", () => renderAlerts());
        document.getElementById("btnRefreshAlerts").addEventListener("click", () => loadAlerts());

        // Reports
        document.getElementById("btnRefreshReport").addEventListener("click", () => {
            loadReportSummary();
            loadTrafficByRegion();
        });
        document.getElementById("btnExportCsv").addEventListener("click", exportReportCsv);
        document.getElementById("btnPrintReport").addEventListener("click", () => {
            const tsEl = document.getElementById("printTimestamp");
            if (tsEl) {
                tsEl.textContent = `Thời điểm xuất: ${new Date().toLocaleString("vi-VN", { hour12: false })} — Người lập: ${state.user.fullName} (${state.user.role})`;
            }
            window.print();
        });

        // Add Node Modal Form (ADMIN)
        document.getElementById("addNodeForm").addEventListener("submit", handleAddNode);

        // Users Management (ADMIN)
        document.getElementById("btnRefreshUsers").addEventListener("click", () => loadUsers());
        document.getElementById("addUserForm").addEventListener("submit", handleAddUser);
    }

    // ==================== Regions (GET /api/regions) ====================
    async function loadRegions() {
        try {
            const { ok, json } = await apiFetch("api/regions");
            if (!ok || !json.success) return;
            state.regions = json.data || [];
            renderRegionOptions();
        } catch (err) {
            console.error("[Regions] Lỗi tải danh sách khu vực:", err);
        }
    }

    function renderRegionOptions() {
        const select = document.getElementById("newNodeRegion");
        if (!select) return;
        if (state.regions.length === 0) {
            select.innerHTML = '<option value="">Không có dữ liệu khu vực</option>';
            return;
        }
        select.innerHTML = state.regions.map((r) => `
            <option value="${r.regionId}">
                ${escapeHtml(r.regionCode)} — ${escapeHtml(r.regionName)} (${escapeHtml(r.country || "")})
            </option>
        `).join("");
    }

    // ==================== Metric History Preload (GET /api/reports/metrics) ====================
    async function loadMetricHistoryForNode(nodeId, limit = 30) {
        if (!nodeId || Number.isNaN(nodeId)) return [];
        try {
            const { ok, json } = await apiFetch(`api/reports/metrics?nodeId=${encodeURIComponent(nodeId)}&limit=${limit}`);
            if (!ok || !json.success || !Array.isArray(json.data)) return [];
            charts.setHistorySeries(String(nodeId), json.data);
            return json.data;
        } catch (err) {
            console.error(`[Metrics] Lỗi nạp lịch sử node #${nodeId}:`, err);
            return [];
        }
    }

    async function preloadClusterHistory() {
        const allNodes = Array.from(state.nodes.values());
        if (allNodes.length === 0) return;

        // Ưu tiên node ONLINE; nếu chưa có node nào ONLINE thì lấy các node có dữ liệu
        const targetNodes = allNodes.some((n) => n.status === "ONLINE")
            ? allNodes.filter((n) => n.status === "ONLINE")
            : allNodes;

        const histories = await Promise.all(targetNodes.map((n) => loadMetricHistoryForNode(n.nodeId, 30)));
        const nonEmpty = histories.filter((arr) => arr.length > 0);
        if (nonEmpty.length === 0) return;

        // Nếu chỉ có 1 node có lịch sử -> dùng thẳng làm chuỗi ALL; nếu nhiều node -> tính trung bình theo từng mốc
        if (nonEmpty.length === 1) {
            charts.setHistorySeries("ALL", nonEmpty[0]);
            return;
        }

        const maxLen = Math.max(...nonEmpty.map((arr) => arr.length));
        const merged = [];
        for (let i = 0; i < maxLen; i += 1) {
            let sumCpu = 0;
            let sumRam = 0;
            let sumBw = 0;
            let sumLat = 0;
            let count = 0;
            let recordedAt = null;
            nonEmpty.forEach((arr) => {
                const offset = arr.length - maxLen + i;
                if (offset >= 0 && arr[offset]) {
                    const m = arr[offset];
                    sumCpu += Number(m.cpuUsage) || 0;
                    sumRam += Number(m.ramUsage) || 0;
                    sumBw += Number(m.bandwidthMbps) || 0;
                    sumLat += Number(m.latencyMs) || 0;
                    recordedAt = m.recordedAt || recordedAt;
                    count += 1;
                }
            });
            if (count > 0) {
                merged.push({
                    recordedAt,
                    cpuUsage: +(sumCpu / count).toFixed(2),
                    ramUsage: +(sumRam / count).toFixed(2),
                    bandwidthMbps: +(sumBw).toFixed(2),
                    latencyMs: Math.round(sumLat / count)
                });
            }
        }
        charts.setHistorySeries("ALL", merged);
    }

    async function preloadInitialMetricHistory() {
        const selected = document.getElementById("chartNodeFilter").value || "ALL";
        if (selected === "ALL") {
            await preloadClusterHistory();
        } else {
            await loadMetricHistoryForNode(Number(selected));
        }
    }

    // ==================== Edge Nodes ====================
    async function loadNodes() {
        try {
            const { ok, json } = await apiFetch("api/nodes");
            if (!ok || !json.success) return;
            state.nodes.clear();
            (json.data || []).forEach((n) => state.nodes.set(n.nodeId, n));
            syncNodeFilterDropdown();
            renderNodes();
            updateKpiCards();
        } catch (err) {
            console.error("[Nodes] Lỗi tải danh sách:", err);
        }
    }

    function syncNodeFilterDropdown() {
        const select = document.getElementById("chartNodeFilter");
        if (!select) return;
        const currentVal = select.value || "ALL";
        select.innerHTML = '<option value="ALL">Toàn cụm ONLINE (Trung bình)</option>';
        state.nodes.forEach((n) => {
            const opt = document.createElement("option");
            opt.value = String(n.nodeId);
            opt.textContent = `#${n.nodeId} — ${n.nodeName} (${n.regionCode || "-"})`;
            select.appendChild(opt);
        });
        if (currentVal === "ALL" || state.nodes.has(Number(currentVal))) {
            select.value = currentVal;
        } else {
            select.value = "ALL";
            charts.setSelectedNode("ALL");
        }
    }

    function renderNodes(highlightNodeId = null) {
        const tbody = document.getElementById("nodesBody");
        if (!tbody) return;
        const statusFilter = document.getElementById("nodeStatusFilter").value;

        const list = Array.from(state.nodes.values()).filter((n) => {
            if (statusFilter === "ALL") return true;
            return n.status === statusFilter;
        });

        if (list.length === 0) {
            tbody.innerHTML = '<tr><td colspan="11" class="text-center text-muted py-4">Không có Edge Node nào khớp bộ lọc.</td></tr>';
            return;
        }

        tbody.innerHTML = list.map((n) => {
            const cpu = n.cpuUsage !== null && n.cpuUsage !== undefined ? Number(n.cpuUsage) : null;
            const ram = n.ramUsage !== null && n.ramUsage !== undefined ? Number(n.ramUsage) : null;
            const bw = n.bandwidthMbps !== null && n.bandwidthMbps !== undefined ? Number(n.bandwidthMbps) : null;
            const lat = n.latencyMs !== null && n.latencyMs !== undefined ? Number(n.latencyMs) : null;

            const cpuHtml = cpu === null ? "-" : `
                <div class="metric-bar-wrap">
                    <div class="d-flex justify-content-between small">
                        <span class="${cpu > 90 ? "text-danger fw-bold" : ""}">${cpu.toFixed(1)}%</span>
                    </div>
                    <div class="metric-bar">
                        <div class="metric-bar-fill" style="width:${Math.min(100, cpu)}%;background:${getMetricColor(cpu)};"></div>
                    </div>
                </div>
            `;

            const ramHtml = ram === null ? "-" : `
                <div class="metric-bar-wrap">
                    <div class="d-flex justify-content-between small">
                        <span>${ram.toFixed(1)}%</span>
                    </div>
                    <div class="metric-bar">
                        <div class="metric-bar-fill" style="width:${Math.min(100, ram)}%;background:#8b5cf6;"></div>
                    </div>
                </div>
            `;

            const latClass = lat !== null && lat > 200 ? "text-danger fw-bold" : "";
            const flashClass = highlightNodeId === n.nodeId ? "flash-row" : "";

            return `
                <tr class="${flashClass}">
                    <td class="fw-semibold">#${n.nodeId}</td>
                    <td class="fw-semibold text-dark">${escapeHtml(n.nodeName)}</td>
                    <td class="text-muted small"><code>${escapeHtml(n.ipAddress || "-")}:${n.port || "-"}</code></td>
                    <td>
                        <span class="badge bg-light text-dark border">${escapeHtml(n.regionCode || "-")}</span>
                        <div class="text-muted" style="font-size:0.74rem;">${escapeHtml(n.regionName || "")}</div>
                    </td>
                    <td><span class="status-badge status-${escapeHtml(n.status)}">${escapeHtml(n.status)}</span></td>
                    <td>${cpuHtml}</td>
                    <td>${ramHtml}</td>
                    <td>${bw === null ? "-" : `${bw.toFixed(1)} Mbps`}</td>
                    <td class="${latClass}">${lat === null ? "-" : `${lat} ms`}</td>
                    <td class="small text-muted">${escapeHtml(formatTime(n.lastHeartbeat))}</td>
                    <td class="text-end no-print">
                        <button type="button" class="btn btn-sm btn-outline-primary py-0 px-2" data-action="focus-node" data-id="${n.nodeId}" title="Xem biểu đồ node này">
                            <i class="bi bi-graph-up"></i>
                        </button>
                        ${isAdmin() ? `
                        <button type="button" class="btn btn-sm btn-outline-danger py-0 px-2 ms-1" data-action="delete-node" data-id="${n.nodeId}" data-name="${escapeHtml(n.nodeName)}" title="Xóa Edge Node">
                            <i class="bi bi-trash"></i>
                        </button>` : ""}
                    </td>
                </tr>
            `;
        }).join("");

        tbody.querySelectorAll('[data-action="focus-node"]').forEach((btn) => {
            btn.addEventListener("click", async () => {
                const id = btn.dataset.id;
                const select = document.getElementById("chartNodeFilter");
                select.value = id;
                charts.setSelectedNode(id);
                await loadMetricHistoryForNode(Number(id));
                window.scrollTo({ top: 0, behavior: "smooth" });
            });
        });

        tbody.querySelectorAll('[data-action="delete-node"]').forEach((btn) => {
            btn.addEventListener("click", () => deleteNode(Number(btn.dataset.id), btn.dataset.name));
        });
    }

    async function handleAddNode(e) {
        e.preventDefault();
        const errBox = document.getElementById("addNodeError");
        const submitBtn = document.getElementById("addNodeSubmitBtn");
        errBox.classList.add("d-none");

        const payload = {
            nodeName: document.getElementById("newNodeName").value.trim(),
            ipAddress: document.getElementById("newNodeIp").value.trim(),
            port: Number(document.getElementById("newNodePort").value),
            regionId: Number(document.getElementById("newNodeRegion").value)
        };

        submitBtn.disabled = true;
        try {
            const { ok, json } = await apiFetch("api/nodes", {
                method: "POST",
                headers: { "Content-Type": "application/json" },
                body: JSON.stringify(payload)
            });
            if (ok && json.success) {
                e.target.reset();
                document.getElementById("newNodeIp").value = state.serverIp || "127.0.0.1";
                renderRegionOptions();
                const modalEl = document.getElementById("addNodeModal");
                if (window.bootstrap && modalEl) {
                    const modal = window.bootstrap.Modal.getInstance(modalEl);
                    if (modal) modal.hide();
                }
                showToast("Edge Node", `Đã thêm thành công ${payload.nodeName}`, "success");
                await loadNodes();
            } else {
                errBox.textContent = json.message || "Không thể thêm Edge Node";
                errBox.classList.remove("d-none");
            }
        } catch (err) {
            errBox.textContent = "Lỗi kết nối máy chủ";
            errBox.classList.remove("d-none");
        } finally {
            submitBtn.disabled = false;
        }
    }

    async function deleteNode(nodeId, nodeName) {
        if (!window.confirm(`Xác nhận xóa Edge Node "${nodeName}" (#${nodeId})?\nMọi metrics và cache của node này cũng sẽ bị xóa.`)) {
            return;
        }
        try {
            const { ok, json } = await apiFetch(`api/nodes?id=${encodeURIComponent(nodeId)}`, {
                method: "DELETE"
            });
            if (ok && json.success) {
                showToast("Edge Node", `Đã xóa ${nodeName}`, "success");
                await loadNodes();
            } else {
                showToast("Lỗi xóa node", json.message || "Không xóa được node", "danger");
            }
        } catch (err) {
            showToast("Lỗi kết nối", err.message, "danger");
        }
    }

    // ==================== Contents & Distribution ====================
    async function loadContents() {
        try {
            const { ok, json } = await apiFetch("api/contents");
            if (!ok || !json.success) return;
            state.contents = json.data || [];
            renderContents();
        } catch (err) {
            console.error("[Contents] Lỗi tải danh sách:", err);
        }
    }

    function renderContents() {
        const tbody = document.getElementById("contentsBody");
        if (!tbody) return;

        if (state.contents.length === 0) {
            tbody.innerHTML = '<tr><td colspan="7" class="text-center text-muted py-4">Chưa có nội dung nào trên Origin Server. Hãy upload file để bắt đầu phân phối.</td></tr>';
            return;
        }

        const allowModify = canModifyContentOrAlerts();

        tbody.innerHTML = state.contents.map((item) => {
            const c = item.content;
            const caches = item.cacheStatuses || [];
            const shaShort = c.checksumSha256 ? `${c.checksumSha256.substring(0, 14)}...` : "-";

            const cacheChips = caches.length === 0
                ? '<span class="text-muted small fst-italic">Chưa phân phối</span>'
                : caches.map((nc) => {
                    const label = nc.nodeName || `Node #${nc.nodeId}`;
                    const status = nc.cacheStatus || "PENDING";
                    return `<span class="cache-chip cache-chip-${escapeHtml(status)}" title="Cập nhật: ${escapeHtml(formatTime(nc.syncedAt))}">
                        ${escapeHtml(label)}: <strong>${escapeHtml(status)}</strong>
                    </span>`;
                }).join("");

            return `
                <tr>
                    <td class="fw-semibold">#${c.contentId}</td>
                    <td>
                        <div class="fw-semibold text-dark">${escapeHtml(c.fileName)}</div>
                        <div class="small text-muted">${formatBytes(c.fileSize)} • ${escapeHtml(c.contentType || "")}</div>
                    </td>
                    <td><span class="badge bg-primary-subtle text-primary fw-bold">v${c.version}</span></td>
                    <td>
                        ${c.dynamic
                            ? `<span class="badge bg-warning-subtle text-warning-emphasis">Động (TTL ${c.ttlSeconds}s)</span>`
                            : `<span class="badge bg-secondary-subtle text-secondary">Tĩnh (TTL ${c.ttlSeconds}s)</span>`}
                    </td>
                    <td>
                        <span class="sha-code" data-sha="${escapeHtml(c.checksumSha256 || "")}" title="Bấm để sao chép SHA-256 đầy đủ">
                            ${escapeHtml(shaShort)}
                        </span>
                    </td>
                    <td>${cacheChips}</td>
                    <td class="text-end no-print text-nowrap">
                        ${allowModify
                            ? `<button type="button" class="btn btn-sm btn-primary py-1 px-2" data-action="distribute" data-id="${c.contentId}">
                                <i class="bi bi-send-fill me-1"></i>Phân phối
                               </button>
                               <button type="button" class="btn btn-sm btn-outline-danger py-1 px-2 ms-1" data-action="delete-content" data-id="${c.contentId}" data-name="${escapeHtml(c.fileName)}" title="Xóa nội dung khỏi Origin">
                                <i class="bi bi-trash"></i>
                               </button>`
                            : '<span class="text-muted small">Chỉ xem</span>'}
                    </td>
                </tr>
            `;
        }).join("");

        tbody.querySelectorAll(".sha-code").forEach((el) => {
            el.addEventListener("click", () => {
                const sha = el.dataset.sha;
                if (sha && navigator.clipboard) {
                    navigator.clipboard.writeText(sha);
                    showToast("SHA-256", "Đã sao chép mã băm SHA-256 vào clipboard", "info");
                }
            });
        });

        tbody.querySelectorAll('[data-action="distribute"]').forEach((btn) => {
            btn.addEventListener("click", () => distributeContent(Number(btn.dataset.id), btn));
        });

        tbody.querySelectorAll('[data-action="delete-content"]').forEach((btn) => {
            btn.addEventListener("click", () => deleteContent(Number(btn.dataset.id), btn.dataset.name));
        });
    }

    async function handleUpload(e) {
        e.preventDefault();
        const formData = new FormData(e.target);
        const msgEl = document.getElementById("uploadMsg");
        const submitBtn = document.getElementById("uploadSubmitBtn");

        msgEl.className = "small mt-2 text-primary";
        msgEl.textContent = "Đang upload và tính mã băm SHA-256 trên Origin Server...";
        submitBtn.disabled = true;

        try {
            const { ok, json } = await apiFetch("api/contents/upload", {
                method: "POST",
                body: formData
            });
            if (ok && json.success) {
                msgEl.className = "small mt-2 text-success fw-semibold";
                msgEl.textContent = `Upload thành công: ${json.data.fileName} (v${json.data.version}) — SHA-256: ${json.data.checksumSha256.substring(0, 16)}...`;
                e.target.reset();
                document.getElementById("uploadTtlInput").value = "300";
                showToast("Upload thành công", `${json.data.fileName} (v${json.data.version}) đã lưu trên Origin`, "success");
                await loadContents();
            } else {
                msgEl.className = "small mt-2 text-danger fw-semibold";
                msgEl.textContent = json.message || "Lỗi upload file";
            }
        } catch (err) {
            msgEl.className = "small mt-2 text-danger fw-semibold";
            msgEl.textContent = `Lỗi kết nối: ${err.message}`;
        } finally {
            submitBtn.disabled = false;
        }
    }

    async function distributeContent(contentId, btnEl) {
        if (btnEl) {
            btnEl.disabled = true;
            btnEl.innerHTML = '<span class="spinner-border spinner-border-sm me-1"></span>Đang đẩy...';
        }
        try {
            const { ok, json } = await apiFetch("api/contents/distribute", {
                method: "POST",
                headers: { "Content-Type": "application/json" },
                body: JSON.stringify({ contentId })
            });
            if (ok && json.success) {
                showToast(
                    "Phân phối nội dung (TCP + GZIP)",
                    `Đang đồng bộ ${json.data.fileName} tới ${json.data.targetNodeCount} Edge Node ONLINE`,
                    "info"
                );
                await loadContents();
            } else {
                showToast("Không thể phân phối", json.message || "Lỗi phân phối nội dung", "warning");
            }
        } catch (err) {
            showToast("Lỗi phân phối", err.message, "danger");
        } finally {
            if (btnEl) {
                btnEl.disabled = false;
                btnEl.innerHTML = '<i class="bi bi-send-fill me-1"></i>Phân phối';
            }
        }
    }

    async function deleteContent(contentId, fileName) {
        if (!window.confirm(`Xác nhận xóa nội dung "${fileName}" (#${contentId}) khỏi Origin Server?\nMetadata, file gốc và trạng thái cache liên quan cũng sẽ bị xóa.`)) {
            return;
        }
        try {
            const { ok, json } = await apiFetch(`api/contents?id=${encodeURIComponent(contentId)}`, {
                method: "DELETE"
            });
            if (ok && json.success) {
                state.contents = state.contents.filter((item) => item.content && item.content.contentId !== contentId);
                renderContents();
                loadReportSummary();
                loadTrafficByRegion();
                showToast("Đã xóa nội dung", `${fileName} đã bị xóa khỏi Origin Server`, "success");
            } else {
                showToast("Lỗi xóa nội dung", json.message || "Không thể xóa nội dung", "danger");
            }
        } catch (err) {
            showToast("Lỗi kết nối", err.message, "danger");
        }
    }

    // ==================== Alerts ====================
    async function loadAlerts() {
        try {
            const { ok, json } = await apiFetch("api/alerts?limit=50");
            if (!ok || !json.success) return;
            state.alerts = json.data || [];
            renderAlerts();
            updateKpiCards();
        } catch (err) {
            console.error("[Alerts] Lỗi tải cảnh báo:", err);
        }
    }

    function renderAlerts() {
        const tbody = document.getElementById("alertsTableBody");
        if (!tbody) return;

        const statusFilter = document.getElementById("alertFilterStatus").value;
        const sevFilter = document.getElementById("alertFilterSeverity").value;
        const allowResolve = canModifyContentOrAlerts();

        const filtered = state.alerts.filter((a) => {
            if (statusFilter === "UNRESOLVED" && a.resolved) return false;
            if (statusFilter === "RESOLVED" && !a.resolved) return false;
            if (sevFilter !== "ALL" && a.severity !== sevFilter) return false;
            return true;
        });

        if (filtered.length === 0) {
            tbody.innerHTML = '<tr><td colspan="7" class="text-center text-muted py-4">Không có cảnh báo nào khớp bộ lọc.</td></tr>';
            return;
        }

        tbody.innerHTML = filtered.map((a) => `
            <tr class="${a.resolved ? "alert-row-resolved" : ""}">
                <td class="fw-semibold">#${a.alertId}</td>
                <td class="small text-muted">${escapeHtml(formatTime(a.createdAt))}</td>
                <td><span class="status-badge status-${escapeHtml(a.severity)}">${escapeHtml(a.severity)}</span></td>
                <td class="fw-semibold">${escapeHtml(a.nodeName || `Node #${a.nodeId}`)}</td>
                <td>${escapeHtml(a.message)}</td>
                <td>
                    ${a.resolved
                        ? '<span class="badge bg-success-subtle text-success">Đã xử lý</span>'
                        : '<span class="badge bg-danger-subtle text-danger">Chưa xử lý</span>'}
                </td>
                <td class="text-end no-print">
                    ${!a.resolved && allowResolve
                        ? `<button type="button" class="btn btn-sm btn-outline-success py-0 px-2" data-action="resolve-alert" data-id="${a.alertId}">
                            <i class="bi bi-check2-circle me-1"></i>Xử lý
                           </button>`
                        : '<span class="text-muted small">-</span>'}
                </td>
            </tr>
        `).join("");

        tbody.querySelectorAll('[data-action="resolve-alert"]').forEach((btn) => {
            btn.addEventListener("click", () => resolveAlert(Number(btn.dataset.id)));
        });
    }

    async function resolveAlert(alertId) {
        try {
            const { ok, json } = await apiFetch("api/alerts/resolve", {
                method: "POST",
                headers: { "Content-Type": "application/json" },
                body: JSON.stringify({ alertId })
            });
            if (ok && json.success) {
                const target = state.alerts.find((a) => a.alertId === alertId);
                if (target) target.resolved = true;
                renderAlerts();
                updateKpiCards();
                showToast("Cảnh báo", `Đã đánh dấu xử lý cảnh báo #${alertId}`, "success");
            } else {
                showToast("Lỗi", json.message || "Không cập nhật được cảnh báo", "danger");
            }
        } catch (err) {
            showToast("Lỗi kết nối", err.message, "danger");
        }
    }

    // ==================== Reports & Traffic Analytics ====================
    async function loadReportSummary() {
        try {
            const { ok, json } = await apiFetch("api/reports/summary");
            if (!ok || !json.success || !json.data) return;
            state.report = json.data;
            renderReportSummary();
            updateKpiCards();
        } catch (err) {
            console.error("[Report] Lỗi tải báo cáo:", err);
        }
    }

    async function loadTrafficByRegion() {
        try {
            const { ok, json } = await apiFetch("api/reports/traffic-by-region");
            if (!ok || !json.success) return;
            state.regionTraffic = json.data || [];
            renderTrafficByRegion();
        } catch (err) {
            console.error("[Report] Lỗi tải lưu lượng theo khu vực:", err);
        }
    }

    function scheduleReportRefresh() {
        if (state.reportRefreshTimer) return;
        state.reportRefreshTimer = setTimeout(() => {
            state.reportRefreshTimer = null;
            loadReportSummary();
            loadTrafficByRegion();
        }, 1800);
    }

    function renderReportSummary() {
        const r = state.report;
        document.getElementById("repTotalRequests").textContent = (r.totalRequests || 0).toLocaleString("vi-VN");
        document.getElementById("repHitMissDetail").textContent = `${r.cacheHits || 0} HIT / ${r.cacheMisses || 0} MISS`;
        document.getElementById("repTotalBytes").textContent = formatBytes(r.totalBytesSent || 0);
        document.getElementById("repAvgHitMs").textContent = `${formatNumber(r.avgHitLatencyMs || 0, 1)} ms`;
        document.getElementById("repAvgMissMs").textContent = `${formatNumber(r.avgMissLatencyMs || 0, 1)} ms`;

        const hitMs = Number(r.avgHitLatencyMs) || 0;
        const missMs = Number(r.avgMissLatencyMs) || 0;
        const speedupEl = document.getElementById("repSpeedup");
        if (hitMs > 0 && missMs > hitMs) {
            speedupEl.textContent = `Cache HIT nhanh hơn ${(missMs / hitMs).toFixed(1)}x`;
        } else {
            speedupEl.textContent = "Đang thu thập dữ liệu so sánh";
        }

        document.getElementById("repHitRateBadge").textContent = `${formatNumber(r.hitRatePercent || 0, 1)}% HIT`;

        charts.updateCacheHitChart(r.cacheHits || 0, r.cacheMisses || 0);
        charts.updateTopContentsChart(r.topContents || []);

        const topBody = document.getElementById("topContentsBody");
        const topList = r.topContents || [];
        if (topList.length === 0) {
            topBody.innerHTML = '<tr><td colspan="4" class="text-center text-muted py-3">Chưa có dữ liệu truy cập (chạy TrafficSimulator để sinh log)</td></tr>';
        } else {
            topBody.innerHTML = topList.map((item, idx) => `
                <tr>
                    <td class="fw-bold text-primary">#${idx + 1}</td>
                    <td class="fw-semibold">${escapeHtml(item.fileName)}</td>
                    <td class="text-end fw-semibold">${(item.requestCount || 0).toLocaleString("vi-VN")}</td>
                    <td class="text-end text-muted">${formatBytes(item.bytesSent || 0)}</td>
                </tr>
            `).join("");
        }
    }

    function renderTrafficByRegion() {
        const tbody = document.getElementById("regionTrafficBody");
        charts.updateRegionTrafficChart(state.regionTraffic);
        if (!tbody) return;

        if (state.regionTraffic.length === 0) {
            tbody.innerHTML = '<tr><td colspan="6" class="text-center text-muted py-3">Chưa có dữ liệu khu vực</td></tr>';
            return;
        }

        tbody.innerHTML = state.regionTraffic.map((r) => `
            <tr>
                <td>
                    <span class="badge bg-light text-dark border me-1">${escapeHtml(r.regionCode)}</span>
                    <span class="fw-semibold">${escapeHtml(r.regionName)}</span>
                </td>
                <td class="text-end fw-semibold">${(r.totalRequests || 0).toLocaleString("vi-VN")}</td>
                <td class="text-end small">
                    <span class="text-success fw-semibold">${r.cacheHits || 0}</span> /
                    <span class="text-warning-emphasis fw-semibold">${r.cacheMisses || 0}</span>
                </td>
                <td class="text-end fw-semibold text-primary">${formatNumber(r.hitRatePercent || 0, 1)}%</td>
                <td class="text-end text-muted">${formatBytes(r.totalBytesSent || 0)}</td>
                <td class="text-end fw-semibold">${formatNumber(r.avgLatencyMs || 0, 1)} ms</td>
            </tr>
        `).join("");
    }

    function renderLiveAccessLogs() {
        const tbody = document.getElementById("liveAccessLogsBody");
        const badge = document.getElementById("liveLogCount");
        if (badge) {
            badge.textContent = `${state.liveLogCounter} sự kiện mới`;
        }
        if (!tbody) return;

        if (state.liveLogs.length === 0) {
            tbody.innerHTML = '<tr><td colspan="6" class="text-center text-muted py-3">Chờ gói tin từ TrafficSimulator...</td></tr>';
            return;
        }

        tbody.innerHTML = state.liveLogs.map((log) => {
            const node = state.nodes.get(log.nodeId);
            const nodeLabel = node ? node.nodeName : `Node #${log.nodeId}`;
            const contentMatch = state.contents.find((x) => x.content && x.content.contentId === log.contentId);
            const contentLabel = contentMatch ? contentMatch.content.fileName : `Content #${log.contentId}`;
            const hitBadge = log.cacheHit
                ? '<span class="status-badge status-HIT">HIT</span>'
                : '<span class="status-badge status-MISS">MISS</span>';

            return `
                <tr>
                    <td class="text-muted">${escapeHtml(log.timeLabel)}</td>
                    <td class="fw-semibold">${escapeHtml(nodeLabel)}</td>
                    <td>${escapeHtml(contentLabel)}</td>
                    <td><code>${escapeHtml(log.clientIp || "-")}</code></td>
                    <td>${hitBadge}</td>
                    <td class="text-end fw-semibold">${log.responseTimeMs} ms</td>
                </tr>
            `;
        }).join("");
    }

    // ==================== User Management (ADMIN ONLY: /api/users) ====================
    async function loadUsers() {
        if (!isAdmin()) return;
        try {
            const { ok, json } = await apiFetch("api/users");
            if (!ok || !json.success) return;
            state.users = json.data || [];
            renderUsers();
        } catch (err) {
            console.error("[Users] Lỗi tải danh sách tài khoản:", err);
        }
    }

    function renderUsers() {
        const tbody = document.getElementById("usersTableBody");
        if (!tbody) return;

        if (state.users.length === 0) {
            tbody.innerHTML = '<tr><td colspan="6" class="text-center text-muted py-4">Chưa có tài khoản nào.</td></tr>';
            return;
        }

        tbody.innerHTML = state.users.map((u) => {
            const isSelf = state.user && u.userId === state.user.userId;
            return `
                <tr>
                    <td class="fw-semibold">#${u.userId}</td>
                    <td><code>${escapeHtml(u.username)}</code></td>
                    <td class="fw-semibold text-dark">${escapeHtml(u.fullName)}</td>
                    <td><span class="role-badge role-${escapeHtml(u.roleName)}">${escapeHtml(u.roleName)}</span></td>
                    <td class="small text-muted">${escapeHtml(formatTime(u.createdAt))}</td>
                    <td class="text-end no-print">
                        ${isSelf
                            ? '<span class="badge bg-light text-secondary border">Đang đăng nhập</span>'
                            : `<button type="button" class="btn btn-sm btn-outline-danger py-0 px-2" data-action="delete-user" data-id="${u.userId}" data-name="${escapeHtml(u.username)}">
                                <i class="bi bi-trash me-1"></i>Xóa
                               </button>`}
                    </td>
                </tr>
            `;
        }).join("");

        tbody.querySelectorAll('[data-action="delete-user"]').forEach((btn) => {
            btn.addEventListener("click", () => deleteUser(Number(btn.dataset.id), btn.dataset.name));
        });
    }

    async function handleAddUser(e) {
        e.preventDefault();
        const errBox = document.getElementById("addUserError");
        const submitBtn = document.getElementById("addUserSubmitBtn");
        errBox.classList.add("d-none");

        const payload = {
            username: document.getElementById("newUserUsername").value.trim(),
            fullName: document.getElementById("newUserFullName").value.trim(),
            password: document.getElementById("newUserPassword").value,
            role: document.getElementById("newUserRole").value
        };

        submitBtn.disabled = true;
        try {
            const { ok, json } = await apiFetch("api/users", {
                method: "POST",
                headers: { "Content-Type": "application/json" },
                body: JSON.stringify(payload)
            });
            if (ok && json.success) {
                e.target.reset();
                const modalEl = document.getElementById("addUserModal");
                if (window.bootstrap && modalEl) {
                    const modal = window.bootstrap.Modal.getInstance(modalEl);
                    if (modal) modal.hide();
                }
                showToast("Tài khoản", `Đã tạo tài khoản ${payload.username} (${payload.role})`, "success");
                await loadUsers();
            } else {
                errBox.textContent = json.message || "Không thể tạo tài khoản";
                errBox.classList.remove("d-none");
            }
        } catch (err) {
            errBox.textContent = "Lỗi kết nối máy chủ";
            errBox.classList.remove("d-none");
        } finally {
            submitBtn.disabled = false;
        }
    }

    async function deleteUser(userId, username) {
        if (!window.confirm(`Xác nhận xóa tài khoản "${username}" (#${userId})?`)) {
            return;
        }
        try {
            const { ok, json } = await apiFetch(`api/users?id=${encodeURIComponent(userId)}`, {
                method: "DELETE"
            });
            if (ok && json.success) {
                showToast("Tài khoản", `Đã xóa tài khoản ${username}`, "success");
                await loadUsers();
            } else {
                showToast("Lỗi xóa tài khoản", json.message || "Không xóa được tài khoản", "danger");
            }
        } catch (err) {
            showToast("Lỗi kết nối", err.message, "danger");
        }
    }

    // ==================== KPI Cards ====================
    function updateKpiCards() {
        const allNodes = Array.from(state.nodes.values());
        const onlineNodes = allNodes.filter((n) => n.status === "ONLINE");

        let totalBw = 0;
        let sumCpu = 0;
        let sumRam = 0;
        let sumLat = 0;
        let metricCount = 0;

        onlineNodes.forEach((n) => {
            if (n.cpuUsage !== null && n.cpuUsage !== undefined) {
                sumCpu += Number(n.cpuUsage) || 0;
                sumRam += Number(n.ramUsage) || 0;
                totalBw += Number(n.bandwidthMbps) || 0;
                sumLat += Number(n.latencyMs) || 0;
                metricCount += 1;
            }
        });

        const avgCpu = metricCount > 0 ? sumCpu / metricCount : 0;
        const avgRam = metricCount > 0 ? sumRam / metricCount : 0;
        const avgLat = metricCount > 0 ? Math.round(sumLat / metricCount) : 0;

        document.getElementById("kpiOnlineNodes").textContent = `${onlineNodes.length} / ${allNodes.length}`;
        document.getElementById("kpiTotalBandwidth").textContent = `Tổng băng thông: ${totalBw.toFixed(1)} Mbps`;

        document.getElementById("kpiAvgCpu").textContent = `${avgCpu.toFixed(1)}%`;
        document.getElementById("kpiAvgLatency").textContent = `RAM: ${avgRam.toFixed(1)}% • Latency TB: ${avgLat} ms`;

        const r = state.report;
        document.getElementById("kpiHitRate").textContent = `${formatNumber(r.hitRatePercent || 0, 1)}%`;
        document.getElementById("kpiHitMissCounts").textContent = `${r.cacheHits || 0} HIT • ${r.cacheMisses || 0} MISS (${r.totalRequests || 0} req)`;

        const unresolved = state.alerts.filter((a) => !a.resolved);
        const criticalCount = unresolved.filter((a) => a.severity === "CRITICAL").length;
        const warningCount = unresolved.filter((a) => a.severity === "WARNING").length;

        document.getElementById("kpiUnresolvedAlerts").textContent = String(unresolved.length);
        document.getElementById("kpiSeverityCounts").textContent = `${criticalCount} CRITICAL • ${warningCount} WARNING`;

        const bellBadge = document.getElementById("unresolvedAlertBadge");
        const tabBadge = document.getElementById("tabAlertBadge");
        [bellBadge, tabBadge].forEach((el) => {
            if (!el) return;
            el.textContent = String(unresolved.length);
            el.classList.toggle("d-none", unresolved.length === 0);
        });
    }

    // ==================== WebSocket Realtime Wiring ====================
    function setupWebSocket() {
        const wsBadge = document.getElementById("wsBadge");
        const wsBadgeText = document.getElementById("wsBadgeText");
        const wsRttBadge = document.getElementById("wsRttBadge");

        wsClient.onStatusChange((status, meta) => {
            if (status === "CONNECTED") {
                wsBadge.className = "ws-pill ws-pill-online";
                wsBadgeText.textContent = "WS: Realtime Online";
            } else if (status === "CONNECTING" || status === "RECONNECTING") {
                wsBadge.className = "ws-pill ws-pill-connecting";
                wsBadgeText.textContent = status === "RECONNECTING"
                    ? `WS: Đang kết nối lại (#${meta.attempt})...`
                    : "WS: Đang kết nối...";
            } else if (status === "ERROR" || status === "CLOSED") {
                wsBadge.className = "ws-pill ws-pill-offline";
                wsBadgeText.textContent = "WS: Mất kết nối";
            } else if (status === "PONG" && meta.rtt !== null) {
                wsRttBadge.textContent = `WS RTT: ${meta.rtt} ms`;
            }
        });

        wsClient.on("CONNECTED", (d) => {
            if (d && d.serverIp) {
                state.serverIp = d.serverIp;
                const ipInput = document.getElementById("newNodeIp");
                if (ipInput && (!ipInput.value || ipInput.value === "127.0.0.1")) {
                    ipInput.value = d.serverIp;
                }
            }
        });

        // 1. METRIC_UPDATE: cập nhật bảng node + KPI + biểu đồ Chart.js
        wsClient.on("METRIC_UPDATE", (d, envelope) => {
            if (!d || !d.nodeId) return;
            const existing = state.nodes.get(d.nodeId) || {
                nodeId: d.nodeId,
                nodeName: d.nodeName || `Node-${d.nodeId}`,
                regionCode: "-"
            };
            existing.status = d.status || "ONLINE";
            if (d.ipAddress) {
                existing.ipAddress = d.ipAddress;
            }
            existing.cpuUsage = d.cpu;
            existing.ramUsage = d.ram;
            existing.bandwidthMbps = d.bandwidth;
            existing.latencyMs = d.latency;
            existing.lastHeartbeat = formatTime(envelope.timestamp || Date.now());
            state.nodes.set(d.nodeId, existing);

            const onlineNodes = Array.from(state.nodes.values()).filter((n) => n.status === "ONLINE");
            charts.recordNodeMetric(d.nodeId, d, onlineNodes, envelope.timestamp);
            renderNodes(d.nodeId);
            updateKpiCards();
        });

        // 2. NODE_STATUS: phát hiện Node OFFLINE / ONLINE
        wsClient.on("NODE_STATUS", (d) => {
            if (!d || !d.nodeId) return;
            const existing = state.nodes.get(d.nodeId);
            if (existing) {
                existing.status = d.status;
                renderNodes(d.nodeId);
                updateKpiCards();
                if (d.status === "OFFLINE") {
                    showToast("Edge Node OFFLINE", `${existing.nodeName} đã chuyển sang trạng thái OFFLINE`, "danger");
                }
            }
        });

        // 3. SYNC_STATUS: cập nhật trạng thái đồng bộ / xóa cache (PURGE) trên từng Edge Node
        wsClient.on("SYNC_STATUS", (d, envelope) => {
            if (!d || !d.contentId || !d.nodeId) return;
            const node = state.nodes.get(d.nodeId);
            const nodeName = node ? node.nodeName : `Node #${d.nodeId}`;

            if (d.cacheStatus === "PURGED") {
                showToast(
                    "Đã xóa Cache trên EdgeNode",
                    `${d.fileName || "Content #" + d.contentId} → ${nodeName}: PURGED`,
                    "info"
                );
                return;
            }

            const item = state.contents.find((x) => x.content && x.content.contentId === d.contentId);
            if (item) {
                if (!Array.isArray(item.cacheStatuses)) item.cacheStatuses = [];
                const existingCache = item.cacheStatuses.find((c) => c.nodeId === d.nodeId);
                if (existingCache) {
                    existingCache.cacheStatus = d.cacheStatus;
                    existingCache.syncedAt = formatTime(envelope.timestamp || Date.now());
                } else {
                    item.cacheStatuses.push({
                        nodeId: d.nodeId,
                        nodeName: nodeName,
                        contentId: d.contentId,
                        cacheStatus: d.cacheStatus,
                        syncedAt: formatTime(envelope.timestamp || Date.now())
                    });
                }
                renderContents();
            } else {
                loadContents();
            }

            const ok = d.cacheStatus === "SYNCED";
            const gzipSuffix = (ok && d.originalLength > 0 && d.compressionSavedPercent !== undefined)
                ? ` (GZIP tiết kiệm ${d.compressionSavedPercent}%)`
                : "";
            showToast(
                ok ? "Đồng bộ Cache thành công" : "Đồng bộ Cache thất bại",
                `${d.fileName || "Content #" + d.contentId} → ${nodeName}: ${d.cacheStatus}${gzipSuffix}`,
                ok ? "success" : "danger"
            );
        });

        // 4. CONTENT_DELETED: đồng bộ tức thì danh sách nội dung khi 1 tab xóa file trên Origin
        wsClient.on("CONTENT_DELETED", (d) => {
            if (!d || !d.contentId) return;
            const before = state.contents.length;
            state.contents = state.contents.filter((item) => item.content && item.content.contentId !== d.contentId);
            if (state.contents.length !== before) {
                renderContents();
            }
            scheduleReportRefresh();
            showToast("Nội dung đã xóa", `${d.fileName || "Content #" + d.contentId} đã bị xóa khỏi Origin`, "warning");
        });

        // 5. ALERT: cảnh báo CRITICAL / WARNING realtime
        wsClient.on("ALERT", (d, envelope) => {
            if (!d) return;
            const alertObj = {
                alertId: d.alertId || Date.now(),
                nodeId: d.nodeId,
                nodeName: d.nodeName || (state.nodes.get(d.nodeId)?.nodeName) || `Node #${d.nodeId}`,
                severity: d.severity || "WARNING",
                message: d.message || "",
                resolved: false,
                createdAt: formatTime(envelope.timestamp || Date.now())
            };

            const existsIdx = state.alerts.findIndex((a) => a.alertId === alertObj.alertId);
            if (existsIdx >= 0) {
                state.alerts[existsIdx] = alertObj;
            } else {
                state.alerts.unshift(alertObj);
                if (state.alerts.length > 100) state.alerts.pop();
            }

            renderAlerts();
            updateKpiCards();
            showToast(
                `Cảnh báo ${alertObj.severity} — ${alertObj.nodeName}`,
                alertObj.message,
                alertObj.severity === "CRITICAL" ? "danger" : "warning"
            );
        });

        // 6. ACCESS_LOG: cập nhật biểu đồ Cache HIT/MISS và luồng log realtime
        wsClient.on("ACCESS_LOG", (d, envelope) => {
            if (!d) return;
            const r = state.report;
            r.totalRequests = (Number(r.totalRequests) || 0) + 1;
            if (d.cacheHit) {
                r.cacheHits = (Number(r.cacheHits) || 0) + 1;
            } else {
                r.cacheMisses = (Number(r.cacheMisses) || 0) + 1;
            }
            r.hitRatePercent = r.totalRequests > 0
                ? Math.round((r.cacheHits * 10000) / r.totalRequests) / 100
                : 0;
            r.totalBytesSent = (Number(r.totalBytesSent) || 0) + (Number(d.bytesSent) || 0);

            state.liveLogCounter += 1;
            state.liveLogs.unshift({
                timeLabel: new Date(envelope.timestamp || Date.now()).toLocaleTimeString("vi-VN", { hour12: false }),
                nodeId: d.nodeId,
                contentId: d.contentId,
                clientIp: d.clientIp,
                cacheHit: Boolean(d.cacheHit),
                responseTimeMs: d.responseTimeMs,
                bytesSent: d.bytesSent
            });
            if (state.liveLogs.length > 25) state.liveLogs.pop();

            renderReportSummary();
            renderLiveAccessLogs();
            updateKpiCards();

            scheduleReportRefresh();
        });

        wsClient.connect();
    }

    // ==================== CSV Export ====================
    function csvCell(val) {
        const str = val === null || val === undefined ? "" : String(val);
        return `"${str.replace(/"/g, '""')}"`;
    }

    function exportReportCsv() {
        const lines = [];
        const r = state.report;

        lines.push(["BÁO CÁO HỆ THỐNG CDN NHÓM 30 (CMP180)"].map(csvCell).join(","));
        lines.push(["Thời điểm xuất", new Date().toLocaleString("vi-VN", { hour12: false })].map(csvCell).join(","));
        lines.push(["Người xuất", `${state.user.fullName} (${state.user.role})`].map(csvCell).join(","));
        lines.push("");

        lines.push(["=== 1. TỔNG HỢP LƯU LƯỢNG & CACHE ==="].map(csvCell).join(","));
        lines.push(["Chỉ số", "Giá trị"].map(csvCell).join(","));
        lines.push(["Tổng lượt truy cập", r.totalRequests || 0].map(csvCell).join(","));
        lines.push(["Cache HIT", r.cacheHits || 0].map(csvCell).join(","));
        lines.push(["Cache MISS", r.cacheMisses || 0].map(csvCell).join(","));
        lines.push(["Tỷ lệ Cache HIT (%)", r.hitRatePercent || 0].map(csvCell).join(","));
        lines.push(["Tổng lưu lượng (Bytes)", r.totalBytesSent || 0].map(csvCell).join(","));
        lines.push(["Độ trễ TB HIT (ms)", r.avgHitLatencyMs || 0].map(csvCell).join(","));
        lines.push(["Độ trễ TB MISS (ms)", r.avgMissLatencyMs || 0].map(csvCell).join(","));
        lines.push("");

        lines.push(["=== 2. LƯU LƯỢNG THEO KHU VỰC ==="].map(csvCell).join(","));
        lines.push(["Mã khu vực", "Tên khu vực", "Tổng Req", "Cache HIT", "Cache MISS", "Tỷ lệ HIT (%)", "Lưu lượng (Bytes)", "Latency TB (ms)"].map(csvCell).join(","));
        state.regionTraffic.forEach((rg) => {
            lines.push([
                rg.regionCode, rg.regionName, rg.totalRequests, rg.cacheHits, rg.cacheMisses,
                rg.hitRatePercent, rg.totalBytesSent, rg.avgLatencyMs
            ].map(csvCell).join(","));
        });
        lines.push("");

        lines.push(["=== 3. DANH SÁCH EDGE NODES ==="].map(csvCell).join(","));
        lines.push(["Node ID", "Tên Node", "IP:Port", "Khu vực", "Trạng thái", "CPU (%)", "RAM (%)", "Bandwidth (Mbps)", "Latency (ms)", "Heartbeat cuối"].map(csvCell).join(","));
        state.nodes.forEach((n) => {
            lines.push([
                n.nodeId, n.nodeName, `${n.ipAddress || "-"}:${n.port || "-"}`, n.regionCode || "-", n.status,
                n.cpuUsage ?? "-", n.ramUsage ?? "-", n.bandwidthMbps ?? "-", n.latencyMs ?? "-",
                formatTime(n.lastHeartbeat)
            ].map(csvCell).join(","));
        });
        lines.push("");

        lines.push(["=== 4. TOP NỘI DUNG PHỔ BIẾN ==="].map(csvCell).join(","));
        lines.push(["Content ID", "Tên file", "Số lượt truy cập", "Lưu lượng (Bytes)"].map(csvCell).join(","));
        (r.topContents || []).forEach((item) => {
            lines.push([item.contentId, item.fileName, item.requestCount, item.bytesSent].map(csvCell).join(","));
        });
        lines.push("");

        lines.push(["=== 5. CẢNH BÁO GẦN NHẤT ==="].map(csvCell).join(","));
        lines.push(["Alert ID", "Thời gian", "Mức độ", "Node", "Nội dung", "Đã xử lý"].map(csvCell).join(","));
        state.alerts.slice(0, 30).forEach((a) => {
            lines.push([
                a.alertId, formatTime(a.createdAt), a.severity, a.nodeName || a.nodeId,
                a.message, a.resolved ? "Đã xử lý" : "Chưa xử lý"
            ].map(csvCell).join(","));
        });

        const csvContent = "\uFEFF" + lines.join("\r\n");
        const blob = new Blob([csvContent], { type: "text/csv;charset=utf-8;" });
        const url = URL.createObjectURL(blob);
        const link = document.createElement("a");
        const stamp = new Date().toISOString().slice(0, 19).replace(/[:T]/g, "-");
        link.href = url;
        link.download = `CDN_Nhom30_Report_${stamp}.csv`;
        document.body.appendChild(link);
        link.click();
        document.body.removeChild(link);
        URL.revokeObjectURL(url);

        showToast("Xuất báo cáo", "Đã tải xuống file CSV báo cáo hệ thống", "success");
    }

    // Khởi chạy Dashboard
    initDashboard();
})();
