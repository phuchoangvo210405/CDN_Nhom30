/**
 * Quản lý 5 biểu đồ Chart.js realtime cho Dashboard CDN (Phụ trách chính: Nguyễn Trọng Khánh):
 * 1. Line Chart: CPU & RAM (%) theo thời gian thực (nạp lịch sử từ DB + cập nhật realtime 30 điểm).
 * 2. Dual-Axis Line Chart: Bandwidth (Mbps) & Latency (ms) theo thời gian thực.
 * 3. Doughnut Chart: Tỷ lệ Cache HIT vs MISS realtime.
 * 4. Horizontal Bar Chart: Top 5 Nội dung truy cập nhiều nhất.
 * 5. Stacked Bar Chart: Lưu lượng Cache HIT vs MISS theo từng Khu vực (regions).
 */
(function (global) {
    "use strict";

    const MAX_POINTS = 30;

    function createEmptySeries() {
        return {
            labels: [],
            cpu: [],
            ram: [],
            bw: [],
            latency: []
        };
    }

    function formatTimeLabel(ts) {
        if (typeof ts === "string" && ts.trim().length >= 8) {
            // Chuỗi từ Gson Timestamp: "yyyy-MM-dd HH:mm:ss" -> lấy phần "HH:mm:ss"
            const parts = ts.trim().split(" ");
            return parts.length > 1 ? parts[1] : ts.trim();
        }
        const d = ts ? new Date(ts) : new Date();
        return d.toLocaleTimeString("vi-VN", { hour12: false });
    }

    class CdnChartsManager {
        constructor() {
            this.available = typeof global.Chart !== "undefined";
            this.selectedKey = "ALL";
            this.seriesMap = new Map();
            this.seriesMap.set("ALL", createEmptySeries());

            this.cpuRamChart = null;
            this.bwLatencyChart = null;
            this.cacheHitChart = null;
            this.topContentsChart = null;
            this.regionTrafficChart = null;
        }

        init() {
            if (!this.available) {
                console.warn("[Charts] Chart.js chưa được tải. Biểu đồ sẽ tạm ẩn.");
                return;
            }

            this.initCpuRamChart();
            this.initBwLatencyChart();
            this.initCacheHitChart();
            this.initTopContentsChart();
            this.initRegionTrafficChart();
        }

        initCpuRamChart() {
            const canvas = document.getElementById("cpuRamChart");
            if (!canvas) return;
            this.cpuRamChart = new Chart(canvas, {
                type: "line",
                data: {
                    labels: [],
                    datasets: [
                        {
                            label: "CPU (%)",
                            data: [],
                            borderColor: "#2563eb",
                            backgroundColor: "rgba(37, 99, 235, 0.12)",
                            borderWidth: 2.2,
                            fill: true,
                            tension: 0.3,
                            pointRadius: 2.2
                        },
                        {
                            label: "RAM (%)",
                            data: [],
                            borderColor: "#8b5cf6",
                            backgroundColor: "rgba(139, 92, 246, 0.08)",
                            borderWidth: 2.2,
                            fill: true,
                            tension: 0.3,
                            pointRadius: 2.2
                        }
                    ]
                },
                options: {
                    responsive: true,
                    maintainAspectRatio: false,
                    animation: { duration: 220 },
                    interaction: { mode: "index", intersect: false },
                    scales: {
                        y: {
                            min: 0,
                            max: 100,
                            ticks: { callback: (v) => `${v}%` },
                            grid: { color: "rgba(148, 163, 184, 0.18)" }
                        },
                        x: {
                            grid: { display: false },
                            ticks: { maxRotation: 0, autoSkip: true, maxTicksLimit: 7 }
                        }
                    },
                    plugins: {
                        legend: { position: "top" }
                    }
                }
            });
        }

        initBwLatencyChart() {
            const canvas = document.getElementById("bwLatencyChart");
            if (!canvas) return;
            this.bwLatencyChart = new Chart(canvas, {
                type: "line",
                data: {
                    labels: [],
                    datasets: [
                        {
                            label: "Bandwidth (Mbps)",
                            data: [],
                            yAxisID: "yBw",
                            borderColor: "#16a34a",
                            backgroundColor: "rgba(22, 163, 74, 0.12)",
                            borderWidth: 2.2,
                            fill: true,
                            tension: 0.3,
                            pointRadius: 2.2
                        },
                        {
                            label: "Latency (ms)",
                            data: [],
                            yAxisID: "yLat",
                            borderColor: "#f59e0b",
                            backgroundColor: "rgba(245, 158, 11, 0.10)",
                            borderWidth: 2.2,
                            fill: false,
                            tension: 0.3,
                            pointRadius: 2.2
                        }
                    ]
                },
                options: {
                    responsive: true,
                    maintainAspectRatio: false,
                    animation: { duration: 220 },
                    interaction: { mode: "index", intersect: false },
                    scales: {
                        yBw: {
                            type: "linear",
                            position: "left",
                            beginAtZero: true,
                            title: { display: true, text: "Mbps" },
                            grid: { color: "rgba(148, 163, 184, 0.18)" }
                        },
                        yLat: {
                            type: "linear",
                            position: "right",
                            beginAtZero: true,
                            title: { display: true, text: "ms" },
                            grid: { drawOnChartArea: false }
                        },
                        x: {
                            grid: { display: false },
                            ticks: { maxRotation: 0, autoSkip: true, maxTicksLimit: 7 }
                        }
                    },
                    plugins: {
                        legend: { position: "top" }
                    }
                }
            });
        }

        initCacheHitChart() {
            const canvas = document.getElementById("cacheHitChart");
            if (!canvas) return;
            this.cacheHitChart = new Chart(canvas, {
                type: "doughnut",
                data: {
                    labels: ["Cache HIT", "Cache MISS"],
                    datasets: [
                        {
                            data: [0, 0],
                            backgroundColor: ["#16a34a", "#f59e0b"],
                            hoverBackgroundColor: ["#15803d", "#d97706"],
                            borderWidth: 2,
                            borderColor: "#ffffff"
                        }
                    ]
                },
                options: {
                    responsive: true,
                    maintainAspectRatio: false,
                    cutout: "62%",
                    plugins: {
                        legend: { position: "bottom" }
                    }
                }
            });
        }

        initTopContentsChart() {
            const canvas = document.getElementById("topContentsChart");
            if (!canvas) return;
            this.topContentsChart = new Chart(canvas, {
                type: "bar",
                data: {
                    labels: [],
                    datasets: [
                        {
                            label: "Lượt truy cập",
                            data: [],
                            backgroundColor: [
                                "#2563eb",
                                "#0ea5e9",
                                "#14b8a6",
                                "#8b5cf6",
                                "#f59e0b"
                            ],
                            borderRadius: 6,
                            maxBarThickness: 28
                        }
                    ]
                },
                options: {
                    indexAxis: "y",
                    responsive: true,
                    maintainAspectRatio: false,
                    scales: {
                        x: {
                            beginAtZero: true,
                            ticks: { precision: 0 },
                            grid: { color: "rgba(148, 163, 184, 0.18)" }
                        },
                        y: {
                            grid: { display: false }
                        }
                    },
                    plugins: {
                        legend: { display: false }
                    }
                }
            });
        }

        initRegionTrafficChart() {
            const canvas = document.getElementById("regionTrafficChart");
            if (!canvas) return;
            this.regionTrafficChart = new Chart(canvas, {
                type: "bar",
                data: {
                    labels: [],
                    datasets: [
                        {
                            label: "Cache HIT",
                            data: [],
                            backgroundColor: "#16a34a",
                            borderRadius: 4,
                            maxBarThickness: 36
                        },
                        {
                            label: "Cache MISS",
                            data: [],
                            backgroundColor: "#f59e0b",
                            borderRadius: 4,
                            maxBarThickness: 36
                        }
                    ]
                },
                options: {
                    responsive: true,
                    maintainAspectRatio: false,
                    scales: {
                        x: {
                            stacked: true,
                            grid: { display: false }
                        },
                        y: {
                            stacked: true,
                            beginAtZero: true,
                            ticks: { precision: 0 },
                            grid: { color: "rgba(148, 163, 184, 0.18)" }
                        }
                    },
                    plugins: {
                        legend: { position: "bottom" }
                    }
                }
            });
        }

        pushSeriesPoint(key, label, cpu, ram, bw, latency) {
            if (!this.seriesMap.has(key)) {
                this.seriesMap.set(key, createEmptySeries());
            }
            const s = this.seriesMap.get(key);
            s.labels.push(label);
            s.cpu.push(Number(cpu) || 0);
            s.ram.push(Number(ram) || 0);
            s.bw.push(Number(bw) || 0);
            s.latency.push(Number(latency) || 0);

            if (s.labels.length > MAX_POINTS) {
                s.labels.shift();
                s.cpu.shift();
                s.ram.shift();
                s.bw.shift();
                s.latency.shift();
            }
        }

        /**
         * Nạp lịch sử metric từ GET /api/reports/metrics?nodeId=X&limit=30 vào chuỗi biểu đồ.
         */
        setHistorySeries(key, metricsList) {
            const s = createEmptySeries();
            const list = Array.isArray(metricsList) ? metricsList.slice(-MAX_POINTS) : [];
            list.forEach((m) => {
                s.labels.push(formatTimeLabel(m.recordedAt));
                s.cpu.push(Number(m.cpuUsage) || 0);
                s.ram.push(Number(m.ramUsage) || 0);
                s.bw.push(Number(m.bandwidthMbps) || 0);
                s.latency.push(Number(m.latencyMs) || 0);
            });
            this.seriesMap.set(String(key), s);
            if (this.selectedKey === String(key)) {
                this.renderSelectedMetricSeries();
            }
        }

        recordNodeMetric(nodeId, metric, allOnlineNodes, timestamp) {
            const label = formatTimeLabel(timestamp);
            const nodeKey = String(nodeId);
            this.pushSeriesPoint(nodeKey, label, metric.cpu, metric.ram, metric.bandwidth, metric.latency);

            if (allOnlineNodes && allOnlineNodes.length > 0) {
                let sumCpu = 0;
                let sumRam = 0;
                let sumBw = 0;
                let sumLat = 0;
                let count = 0;
                allOnlineNodes.forEach((n) => {
                    if (n.cpuUsage != null) {
                        sumCpu += Number(n.cpuUsage) || 0;
                        sumRam += Number(n.ramUsage) || 0;
                        sumBw += Number(n.bandwidthMbps) || 0;
                        sumLat += Number(n.latencyMs) || 0;
                        count += 1;
                    }
                });
                if (count > 0) {
                    this.pushSeriesPoint(
                        "ALL",
                        label,
                        +(sumCpu / count).toFixed(2),
                        +(sumRam / count).toFixed(2),
                        +(sumBw).toFixed(2),
                        Math.round(sumLat / count)
                    );
                }
            }

            if (this.selectedKey === "ALL" || this.selectedKey === nodeKey) {
                this.renderSelectedMetricSeries();
            }
        }

        setSelectedNode(key) {
            this.selectedKey = String(key || "ALL");
            if (!this.seriesMap.has(this.selectedKey)) {
                this.seriesMap.set(this.selectedKey, createEmptySeries());
            }
            this.renderSelectedMetricSeries();
        }

        clearMetricHistory() {
            this.seriesMap.clear();
            this.seriesMap.set("ALL", createEmptySeries());
            this.renderSelectedMetricSeries();
        }

        renderSelectedMetricSeries() {
            if (!this.available) return;
            const series = this.seriesMap.get(this.selectedKey) || createEmptySeries();

            if (this.cpuRamChart) {
                this.cpuRamChart.data.labels = [...series.labels];
                this.cpuRamChart.data.datasets[0].data = [...series.cpu];
                this.cpuRamChart.data.datasets[1].data = [...series.ram];
                this.cpuRamChart.update();
            }

            if (this.bwLatencyChart) {
                this.bwLatencyChart.data.labels = [...series.labels];
                this.bwLatencyChart.data.datasets[0].data = [...series.bw];
                this.bwLatencyChart.data.datasets[1].data = [...series.latency];
                this.bwLatencyChart.update();
            }
        }

        updateCacheHitChart(hits, misses) {
            if (!this.available || !this.cacheHitChart) return;
            this.cacheHitChart.data.datasets[0].data = [Number(hits) || 0, Number(misses) || 0];
            this.cacheHitChart.update();
        }

        updateTopContentsChart(topContents) {
            if (!this.available || !this.topContentsChart) return;
            const list = Array.isArray(topContents) ? topContents : [];
            this.topContentsChart.data.labels = list.map((item) => item.fileName || `#${item.contentId}`);
            this.topContentsChart.data.datasets[0].data = list.map((item) => Number(item.requestCount) || 0);
            this.topContentsChart.update();
        }

        updateRegionTrafficChart(regionList) {
            if (!this.available || !this.regionTrafficChart) return;
            const list = Array.isArray(regionList) ? regionList : [];
            this.regionTrafficChart.data.labels = list.map((r) => `${r.regionCode} (${r.regionName})`);
            this.regionTrafficChart.data.datasets[0].data = list.map((r) => Number(r.cacheHits) || 0);
            this.regionTrafficChart.data.datasets[1].data = list.map((r) => Number(r.cacheMisses) || 0);
            this.regionTrafficChart.update();
        }

        resizeAll() {
            if (!this.available) return;
            [
                this.cpuRamChart,
                this.bwLatencyChart,
                this.cacheHitChart,
                this.topContentsChart,
                this.regionTrafficChart
            ].forEach((chart) => {
                if (chart) chart.resize();
            });
        }
    }

    global.CdnChartsManager = CdnChartsManager;
})(window);
