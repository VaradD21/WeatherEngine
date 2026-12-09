(() => {
    // Short-lived in-memory JWT only (never stored in localStorage or URL params)
    let authToken = null;

    const loginSection = document.getElementById("loginSection");
    const dashboardSection = document.getElementById("dashboardSection");
    const logoutBtn = document.getElementById("logoutBtn");
    const statusBanner = document.getElementById("statusBanner");

    function showStatus(msg, isError = false) {
        statusBanner.textContent = msg;
        statusBanner.style.display = "block";
        statusBanner.style.background = isError ? "#fde8e8" : "#e6f4ea";
        statusBanner.style.color = isError ? "#a61b1b" : "#137333";
        statusBanner.style.border = isError ? "1px solid #f5c2c2" : "1px solid #b7dfc5";
    }

    async function apiFetch(path, options = {}) {
        const headers = Object.assign({ "Content-Type": "application/json" }, options.headers || {});
        if (authToken) {
            headers["Authorization"] = `Bearer ${authToken}`;
        }
        const res = await fetch(path, Object.assign({}, options, { headers }));
        const text = await res.text();
        let json = null;
        try { json = text ? JSON.parse(text) : null; } catch (_) {}
        if (!res.ok) {
            const errMsg = (json && json.message) ? json.message : `HTTP ${res.status}`;
            if (res.status === 401 || res.status === 403) {
                logout();
            }
            throw new Error(errMsg);
        }
        return json;
    }

    function setLoggedIn(loggedIn) {
        loginSection.style.display = loggedIn ? "none" : "block";
        dashboardSection.style.display = loggedIn ? "block" : "none";
        logoutBtn.style.display = loggedIn ? "inline-block" : "none";
    }

    function logout() {
        authToken = null;
        setLoggedIn(false);
    }

    async function loadOverview() {
        try {
            const data = await apiFetch("/api/admin/overview");
            document.getElementById("overviewStats").innerHTML = `
                <div><strong>Status:</strong> ${data.status}</div>
                <div><strong>Active Simulations:</strong> ${data.activeSimulationsCount}</div>
                <div><strong>Active Reminders:</strong> ${data.activeRemindersCount}</div>
            `;
            document.getElementById("notificationsPre").textContent = JSON.stringify(data.recentNotifications || [], null, 2);
            document.getElementById("auditPre").textContent = JSON.stringify(data.recentAuditLogs || [], null, 2);
        } catch (err) {
            showStatus(`Failed to load overview: ${err.message}`, true);
        }
    }

    document.getElementById("loginForm").addEventListener("submit", async (e) => {
        e.preventDefault();
        try {
            const email = document.getElementById("loginEmail").value.trim();
            const password = document.getElementById("loginPassword").value;
            const res = await apiFetch("/api/auth/login", {
                method: "POST",
                body: JSON.stringify({ email, password })
            });
            authToken = res.token;
            // Verify ADMIN role by loading /api/admin/overview
            await loadOverview();
            setLoggedIn(true);
            showStatus("Signed in as administrator.");
        } catch (err) {
            authToken = null;
            showStatus(`Login failed: ${err.message}`, true);
        }
    });

    logoutBtn.addEventListener("click", () => {
        logout();
        showStatus("Signed out.");
    });

    document.getElementById("refreshOverviewBtn").addEventListener("click", loadOverview);

    document.getElementById("simForm").addEventListener("submit", async (e) => {
        e.preventDefault();
        try {
            const payload = {
                eventType: document.getElementById("eventType").value,
                severity: document.getElementById("severity").value,
                timeWindow: document.getElementById("timeWindow").value,
                locationLabel: document.getElementById("locationLabel").value.trim(),
                latitude: parseFloat(document.getElementById("latitude").value),
                longitude: parseFloat(document.getElementById("longitude").value),
                durationMinutes: parseInt(document.getElementById("durationMinutes").value, 10) || 60
            };
            const res = await apiFetch("/api/admin/simulations", {
                method: "POST",
                body: JSON.stringify(payload)
            });
            showStatus(`${res.banner}: ${res.eventType} started. Matched ${res.matchedReminders} reminder(s), dispatched ${res.notificationsDispatched} notification(s).`);
            await loadOverview();
        } catch (err) {
            showStatus(`Simulation error: ${err.message}`, true);
        }
    });

    document.getElementById("resetSimsBtn").addEventListener("click", async () => {
        try {
            const res = await apiFetch("/api/admin/simulations/reset", { method: "POST" });
            showStatus(`Reset complete. Stopped ${res.stoppedCount} active simulation(s).`);
            await loadOverview();
        } catch (err) {
            showStatus(`Reset failed: ${err.message}`, true);
        }
    });
})();
