const DEFAULT_MOOD = "good";
const TIMELINE_FILTERS = [
    { id: "all", label: "All Entries" },
    { id: "steady", label: "Steady" },
    { id: "neutral", label: "Neutral" },
    { id: "high-energy", label: "High Energy" },
];

const MOOD_META = {
    energized: { journalLabel: "Great", displayLabel: "High Energy" },
    good: { journalLabel: "Good", displayLabel: "Good" },
    steady: { journalLabel: "Okay", displayLabel: "Steady" },
    low: { journalLabel: "Bad", displayLabel: "Low" },
    overwhelmed: { journalLabel: "Terrible", displayLabel: "Overwhelmed" },
};

const state = {
    token: window.localStorage.getItem("mindmirror_token") || "",
    user: null,
    dashboard: null,
    config: null,
    authMode: "login",
    activeView: "dashboard",
    lastNonJournalView: "dashboard",
    searchQuery: "",
    timelineFilter: "all",
    timelineVisibleCount: 6,
    focusEntryId: "",
    selectedMood: DEFAULT_MOOD,
    speechRecognition: null,
    speechSupported: false,
    isListening: false,
    speechManualStop: false,
    journals: [],
    moodSuggestion: null,
    moodSuggestionContent: "",
    moodSuggestionSignature: "",
    moodSuggestionError: "",
    moodSuggestionInFlight: false,
    moodSuggestionRequestId: 0,
    moodSuggestionTimer: null,
    moodManualOverride: false,
    moodManualPanelOpen: false,
};

const elements = {
    authScreen: document.getElementById("auth-screen"),
    dashboardScreen: document.getElementById("dashboard-screen"),
    authForm: document.getElementById("auth-form"),
    authHeading: document.getElementById("auth-heading"),
    authCopy: document.getElementById("auth-copy"),
    authSubmit: document.getElementById("auth-submit"),
    authMessage: document.getElementById("auth-message"),
    authName: document.getElementById("auth-name"),
    authEmail: document.getElementById("auth-email"),
    authPassword: document.getElementById("auth-password"),
    authRegisterFields: Array.from(document.querySelectorAll(".field-register")),
    authToggleButtons: Array.from(document.querySelectorAll("[data-auth-mode]")),
    demoLogin: document.getElementById("demo-login"),
    modelPill: document.getElementById("model-pill"),
    demoPill: document.getElementById("demo-pill"),
    userChip: document.getElementById("user-chip"),
    modelChip: document.getElementById("model-chip"),
    logoutButton: document.getElementById("logout-button"),
    topNewEntry: document.getElementById("top-new-entry"),
    sidebarUserName: document.getElementById("sidebar-user-name"),
    sidebarAvatar: document.getElementById("sidebar-avatar"),
    navButtons: Array.from(document.querySelectorAll("[data-view]")),
    viewScreens: Array.from(document.querySelectorAll(".view-screen")),
    globalSearch: document.getElementById("global-search"),
    dashboardGreeting: document.getElementById("dashboard-greeting"),
    dashboardSubtitle: document.getElementById("dashboard-subtitle"),
    syncPill: document.getElementById("sync-pill"),
    dashboardBannerTitle: document.getElementById("dashboard-banner-title"),
    dashboardBannerCopy: document.getElementById("dashboard-banner-copy"),
    dashboardStatGrid: document.getElementById("dashboard-stat-grid"),
    dashboardWaveform: document.getElementById("dashboard-waveform"),
    dashboardAiCards: document.getElementById("dashboard-ai-cards"),
    dashboardLatestEntry: document.getElementById("dashboard-latest-entry"),
    weeklySummary: document.getElementById("weekly-summary"),
    weeklySummaryPills: document.getElementById("weekly-summary-pills"),
    weeklyProgressPill: document.getElementById("weekly-progress-pill"),
    weeklyMoodGrid: document.getElementById("weekly-mood-grid"),
    weeklyMoodMessage: document.getElementById("weekly-mood-message"),
    weeklyMoodGraph: document.getElementById("weekly-mood-graph"),
    journalBack: document.getElementById("journal-back"),
    journalForm: document.getElementById("journal-form"),
    journalTitle: document.getElementById("journal-title"),
    journalContent: document.getElementById("journal-content"),
    speechToggle: document.getElementById("speech-toggle"),
    speechStatus: document.getElementById("speech-status"),
    sleepHours: document.getElementById("sleep-hours"),
    activityMinutes: document.getElementById("activity-minutes"),
    journalMessage: document.getElementById("journal-message"),
    moodDetectionPanel: document.getElementById("mood-detection-panel"),
    moodDetectedPill: document.getElementById("mood-detected-pill"),
    moodAutoStatus: document.getElementById("mood-auto-status"),
    moodUseSuggestion: document.getElementById("mood-use-suggestion"),
    moodManualToggle: document.getElementById("mood-manual-toggle"),
    moodManualPanel: document.getElementById("mood-manual-panel"),
    moodButtons: Array.from(document.querySelectorAll(".mood-chip")),
    insightsHeaderPills: document.getElementById("insights-header-pills"),
    emotionProfile: document.getElementById("emotion-profile"),
    reflectivePrompt: document.getElementById("reflective-prompt"),
    awarenessNudge: document.getElementById("awareness-nudge"),
    sentimentMix: document.getElementById("sentiment-mix"),
    patternList: document.getElementById("pattern-list"),
    insightsWaveform: document.getElementById("insights-waveform"),
    timelineFilters: document.getElementById("timeline-filters"),
    timelineList: document.getElementById("timeline-list"),
    timelineLoadMore: document.getElementById("timeline-load-more"),
    timelineHighlightCard: document.getElementById("timeline-highlight-card"),
    timelineTagList: document.getElementById("timeline-tag-list"),
    timelineMiniWave: document.getElementById("timeline-mini-wave"),
};

document.addEventListener("DOMContentLoaded", init);
document.addEventListener("click", handleDocumentClick);

async function init() {
    bindEvents();
    setAuthMode("login");
    setMood(DEFAULT_MOOD);
    renderViewState();
    await loadConfig();
    setupSpeechRecognition();
    renderMoodAutomationState();

    if (!state.token) {
        showAuth();
        return;
    }

    try {
        await hydrateSession();
    } catch (error) {
        clearSession();
        showAuth();
        setMessage(elements.authMessage, error.message || "Your session expired. Please sign in again.", "error");
    }
}

function bindEvents() {
    elements.authToggleButtons.forEach((button) => {
        button.addEventListener("click", () => setAuthMode(button.dataset.authMode));
    });

    elements.authForm.addEventListener("submit", handleAuthSubmit);
    elements.demoLogin.addEventListener("click", handleDemoLogin);
    elements.logoutButton.addEventListener("click", handleLogout);
    elements.topNewEntry.addEventListener("click", openJournalView);
    elements.journalBack.addEventListener("click", () => setActiveView(state.lastNonJournalView || "dashboard"));
    elements.globalSearch.addEventListener("input", handleSearchInput);
    elements.timelineLoadMore.addEventListener("click", handleTimelineLoadMore);
    elements.journalForm.addEventListener("submit", handleJournalSubmit);
    elements.journalContent.addEventListener("input", handleJournalContentInput);
    elements.sleepHours.addEventListener("input", handleJournalSignalInput);
    elements.activityMinutes.addEventListener("input", handleJournalSignalInput);
    elements.speechToggle.addEventListener("click", toggleSpeechRecognition);
    elements.moodUseSuggestion.addEventListener("click", applySuggestedMood);
    elements.moodManualToggle.addEventListener("click", toggleManualMoodPanel);
    elements.navButtons.forEach((button) => {
        button.addEventListener("click", () => setActiveView(button.dataset.view));
    });
    elements.moodButtons.forEach((button) => {
        button.addEventListener("click", () => setMood(button.dataset.mood, { source: "manual" }));
    });
}

function handleDocumentClick(event) {
    const viewLink = event.target.closest("[data-view-link]");
    if (viewLink) {
        setActiveView(viewLink.dataset.viewLink);
        return;
    }

    const openJournalButton = event.target.closest("[data-open-journal]");
    if (openJournalButton) {
        openJournalView();
        return;
    }

    const entryOpenButton = event.target.closest("[data-entry-open='timeline']");
    if (entryOpenButton) {
        state.focusEntryId = entryOpenButton.dataset.entryId || "";
        setActiveView("timeline");
        window.setTimeout(scrollFocusedTimelineEntryIntoView, 40);
        return;
    }

    const filterButton = event.target.closest("[data-timeline-filter]");
    if (filterButton) {
        state.timelineFilter = filterButton.dataset.timelineFilter;
        state.timelineVisibleCount = 6;
        renderTimelineView();
    }
}

async function loadConfig() {
    try {
        state.config = await api("/api/config", { auth: false });
    } catch (error) {
        state.config = {
            hasHuggingFaceToken: false,
            demoEmail: "demo@mindmirror.ai",
            demoPassword: "MindMirror123!",
        };
    }

    elements.modelPill.textContent = state.config.hasHuggingFaceToken ? "Live model bridge" : "Local heuristic fallback";
    elements.demoPill.textContent = `Demo: ${state.config.demoEmail}`;
}

function setAuthMode(mode) {
    state.authMode = mode;
    const isRegister = mode === "register";

    elements.authToggleButtons.forEach((button) => {
        button.classList.toggle("active", button.dataset.authMode === mode);
    });

    elements.authRegisterFields.forEach((field) => {
        field.classList.toggle("hidden", !isRegister);
    });

    elements.authHeading.textContent = isRegister ? "Create your space" : "Welcome back";
    elements.authCopy.textContent = isRegister
        ? "Create an account to start journaling, noticing patterns, and building weekly clarity."
         : "Sign in to continue to your private journal, prompts, and weekly reflection.";
    elements.authSubmit.textContent = isRegister ? "Create Account" : "Continue";
    elements.authPassword.autocomplete = isRegister ? "new-password" : "current-password";
    setMessage(elements.authMessage, "", "");
}

function setActiveView(view) {
    if (!["dashboard", "journal", "insights", "timeline"].includes(view)) {
        return;
    }
    if (view !== "journal") {
        state.lastNonJournalView = view;
    }
    state.activeView = view;
    renderViewState();
    if (state.dashboard) {
        renderApp();
    }
}

function openJournalView() {
    if (state.activeView !== "journal") {
        state.lastNonJournalView = state.activeView;
    }
    state.activeView = "journal";
    renderViewState();
}

function renderViewState() {
    elements.viewScreens.forEach((section) => {
        section.classList.toggle("is-active", section.id === `view-${state.activeView}`);
    });
    elements.navButtons.forEach((button) => {
        button.classList.toggle("active", button.dataset.view === state.activeView);
    });
    elements.globalSearch.placeholder = {
        dashboard: "Search insights or entries...",
        journal: "Search entries while you write...",
        insights: "Search prompts, patterns, or entries...",
        timeline: "Search entries...",
    }[state.activeView] || "Search insights or entries...";
    elements.globalSearch.value = state.searchQuery;
}

function normalizeMoodValue(mood) {
    return ["overwhelmed", "low", "steady", "good", "energized"].includes(mood) ? mood : DEFAULT_MOOD;
}

function setMood(mood, options = {}) {
    const { source = "system" } = options;
    state.selectedMood = normalizeMoodValue(mood);
    state.moodManualOverride = source === "manual";
    if (source === "manual") {
        state.moodManualPanelOpen = true;
    } else {
        state.moodManualPanelOpen = false;
    }
    elements.moodButtons.forEach((button) => {
        button.classList.toggle("active", button.dataset.mood === state.selectedMood);
    });
    renderMoodAutomationState();
}

function canDetectMoodFromContent(content) {
    const trimmed = String(content || "").trim();
    return trimmed.length >= 28 && trimmed.split(/\s+/).length >= 6;
}

function readMoodSuggestionInputs(contentOverride = elements.journalContent.value) {
    const content = String(contentOverride || "").trim();
    const sleepHours = Number(elements.sleepHours.value || 0);
    const activityMinutes = Number(elements.activityMinutes.value || 0);
    return {
        content,
        sleepHours,
        activityMinutes,
        signature: `${content}::${sleepHours}::${activityMinutes}`,
    };
}

function scheduleMoodSuggestion() {
    if (state.moodSuggestionTimer) {
        window.clearTimeout(state.moodSuggestionTimer);
        state.moodSuggestionTimer = null;
    }

    const inputs = readMoodSuggestionInputs();
    state.moodSuggestionError = "";

    if (!inputs.content) {
        resetJournalMoodAutomation();
        setMood(DEFAULT_MOOD);
        return;
    }

    if (!canDetectMoodFromContent(inputs.content)) {
        state.moodSuggestion = null;
        state.moodSuggestionContent = "";
        state.moodSuggestionSignature = "";
        state.moodSuggestionInFlight = false;
        renderMoodAutomationState();
        return;
    }

    state.moodSuggestionInFlight = true;
    renderMoodAutomationState();
    state.moodSuggestionTimer = window.setTimeout(() => {
        fetchMoodSuggestion(inputs.content, { force: false, showLoading: false });
    }, 700);
}

function handleJournalContentInput() {
    scheduleMoodSuggestion();
}

function handleJournalSignalInput() {
    if (!elements.journalContent.value.trim()) {
        renderMoodAutomationState();
        return;
    }
    scheduleMoodSuggestion();
}

function handleSearchInput(event) {
    state.searchQuery = event.target.value.trim();
    state.timelineVisibleCount = 6;
    if (state.dashboard) {
        renderApp();
    }
}
async function fetchMoodSuggestion(content, options = {}) {
    const { force = false, showLoading = true } = options;
    const inputs = readMoodSuggestionInputs(content);
    if (!canDetectMoodFromContent(inputs.content) || !state.token) {
        state.moodSuggestionInFlight = false;
        renderMoodAutomationState();
        return null;
    }

    if (!force && state.moodSuggestion && state.moodSuggestionSignature === inputs.signature) {
        state.moodSuggestionInFlight = false;
        renderMoodAutomationState();
        return state.moodSuggestion;
    }

    const requestId = state.moodSuggestionRequestId + 1;
    state.moodSuggestionRequestId = requestId;
    state.moodSuggestionInFlight = true;
    state.moodSuggestionError = "";
    if (showLoading) {
        renderMoodAutomationState();
    }

    try {
        const response = await api("/api/journals/mood-suggestion", {
            method: "POST",
            body: {
                content: inputs.content,
                sleepHours: inputs.sleepHours,
                activityMinutes: inputs.activityMinutes,
            },
        });
        if (requestId !== state.moodSuggestionRequestId) {
            return state.moodSuggestion;
        }
        state.moodSuggestion = response.suggestion || null;
        state.moodSuggestionContent = inputs.content;
        state.moodSuggestionSignature = inputs.signature;
        if (state.moodSuggestion && !state.moodManualOverride) {
            setMood(state.moodSuggestion.mood, { source: "auto" });
        } else {
            renderMoodAutomationState();
        }
        return state.moodSuggestion;
    } catch (error) {
        if (requestId !== state.moodSuggestionRequestId) {
            return null;
        }
        state.moodSuggestion = null;
        state.moodSuggestionContent = "";
        state.moodSuggestionSignature = "";
        state.moodSuggestionError = error.message || "Mind Mirror could not detect the mood right now.";
        renderMoodAutomationState();
        return null;
    } finally {
        if (requestId === state.moodSuggestionRequestId) {
            state.moodSuggestionInFlight = false;
            renderMoodAutomationState();
        }
    }
}

async function resolveMoodForSubmission(content) {
    if (state.moodSuggestionTimer) {
        window.clearTimeout(state.moodSuggestionTimer);
        state.moodSuggestionTimer = null;
    }

    if (state.moodManualOverride) {
        return normalizeMoodValue(state.selectedMood);
    }

    const inputs = readMoodSuggestionInputs(content);
    if (!canDetectMoodFromContent(inputs.content)) {
        return "auto";
    }
    if (state.moodSuggestion && state.moodSuggestionSignature === inputs.signature) {
        return normalizeMoodValue(state.moodSuggestion.mood);
    }
    const suggestion = await fetchMoodSuggestion(inputs.content, { force: true, showLoading: true });
    return suggestion?.mood || "auto";
}

function applySuggestedMood() {
    if (!state.moodSuggestion) {
        return;
    }
    state.moodManualPanelOpen = false;
    setMood(state.moodSuggestion.mood, { source: "auto" });
}

function resetJournalMoodAutomation() {
    if (state.moodSuggestionTimer) {
        window.clearTimeout(state.moodSuggestionTimer);
        state.moodSuggestionTimer = null;
    }
    state.moodSuggestion = null;
    state.moodSuggestionContent = "";
    state.moodSuggestionSignature = "";
    state.moodSuggestionError = "";
    state.moodSuggestionInFlight = false;
    state.moodSuggestionRequestId += 1;
    state.moodManualOverride = false;
    state.moodManualPanelOpen = false;
    renderMoodAutomationState();
}

function toggleManualMoodPanel() {
    const content = elements.journalContent ? elements.journalContent.value.trim() : "";
    if (!content) {
        return;
    }
    state.moodManualPanelOpen = !state.moodManualPanelOpen;
    renderMoodAutomationState();
}

function renderMoodAutomationState() {
    const suggestion = state.moodSuggestion;
    const content = elements.journalContent ? elements.journalContent.value.trim() : "";
    const hasEnoughContent = canDetectMoodFromContent(content);
    const showUseSuggestion = Boolean(
        suggestion
        && state.moodManualOverride
        && normalizeMoodValue(state.selectedMood) !== normalizeMoodValue(suggestion.mood)
    );
    const showManualToggle = Boolean(content && (hasEnoughContent || suggestion || state.moodManualOverride));

    elements.moodUseSuggestion.classList.toggle("hidden", !showUseSuggestion);
    elements.moodManualToggle.classList.toggle("hidden", !showManualToggle);
    elements.moodManualPanel.classList.toggle("hidden", !(showManualToggle && state.moodManualPanelOpen));
    elements.moodManualToggle.textContent = state.moodManualPanelOpen ? "Hide manual options" : "Adjust manually";

    elements.moodDetectionPanel.dataset.state = "idle";
    elements.moodDetectionPanel.dataset.mood = "";
    elements.moodDetectedPill.classList.add("hidden");
    elements.moodDetectedPill.textContent = "";
    elements.moodDetectedPill.dataset.mood = "";

    if (!content) {
        setMessage(elements.moodAutoStatus, "Write a little and Mind Mirror will detect the mood for you.", "");
        return;
    }
    if (!hasEnoughContent) {
        elements.moodDetectionPanel.dataset.state = "typing";
        setMessage(elements.moodAutoStatus, "Keep writing a little more to unlock mood detection.", "");
        return;
    }
    if (state.moodSuggestionInFlight) {
        elements.moodDetectionPanel.dataset.state = "loading";
        setMessage(elements.moodAutoStatus, "Reading the entry and detecting today's mood...", "");
        return;
    }
    if (state.moodSuggestionError) {
        elements.moodDetectionPanel.dataset.state = "error";
        setMessage(elements.moodAutoStatus, state.moodSuggestionError, "error");
        return;
    }
    if (!suggestion) {
        elements.moodDetectionPanel.dataset.state = "ready";
        setMessage(elements.moodAutoStatus, "Mood will appear here before analysis.", "");
        return;
    }

    const moodValue = normalizeMoodValue(suggestion.mood);
    const moodLabel = friendlyJournalMoodLabel(moodValue);
    elements.moodDetectionPanel.dataset.state = state.moodManualOverride ? "manual" : "detected";
    elements.moodDetectionPanel.dataset.mood = moodValue;
    elements.moodDetectedPill.dataset.mood = moodValue;
    elements.moodDetectedPill.textContent = state.moodManualOverride ? `Detected: ${moodLabel}` : moodLabel;
    elements.moodDetectedPill.classList.remove("hidden");

    const baseText = state.moodManualOverride
        ? `Mind Mirror reads this entry as ${moodLabel}. ${suggestion.rationale}`
        : suggestion.rationale;
    const message = showUseSuggestion ? `${baseText} Manual override is active.` : baseText;
    setMessage(elements.moodAutoStatus, message, showUseSuggestion ? "" : "success");
}

async function handleAuthSubmit(event) {
    event.preventDefault();
    setMessage(elements.authMessage, "Working on it...", "");

    const payload = {
        email: elements.authEmail.value.trim(),
        password: elements.authPassword.value,
    };
    if (state.authMode === "register") {
        payload.name = elements.authName.value.trim();
    }

    try {
        const endpoint = state.authMode === "register" ? "/api/auth/register" : "/api/auth/login";
        const response = await api(endpoint, {
            method: "POST",
            auth: false,
            body: payload,
        });
        await completeAuth(response);
    } catch (error) {
        setMessage(elements.authMessage, error.message || "Authentication failed.", "error");
    }
}

async function handleDemoLogin() {
    try {
        const response = await api("/api/auth/login", {
            method: "POST",
            auth: false,
            body: {
                email: state.config.demoEmail,
                password: state.config.demoPassword,
            },
        });
        await completeAuth(response);
    } catch (error) {
        setMessage(elements.authMessage, error.message || "Unable to access the demo account.", "error");
    }
}

async function completeAuth(response) {
    state.token = response.token;
    state.user = response.user;
    window.localStorage.setItem("mindmirror_token", state.token);
    setMessage(elements.authMessage, "Access granted. Loading workspace...", "success");
    await loadDashboard();
    showDashboard();
}

async function hydrateSession() {
    const me = await api("/api/auth/me");
    state.user = me.user;
    await loadDashboard();
    showDashboard();
}

async function handleLogout() {
    try {
        await api("/api/auth/logout", { method: "POST", body: {} });
    } catch (error) {
        console.warn(error);
    }
    clearSession();
    showAuth();
}

function clearSession() {
    state.token = "";
    state.user = null;
    state.dashboard = null;
    state.activeView = "dashboard";
    state.lastNonJournalView = "dashboard";
    state.searchQuery = "";
    state.timelineFilter = "all";
    state.timelineVisibleCount = 6;
    state.focusEntryId = "";
    state.journals = [];
    resetJournalMoodAutomation();
    setMood(DEFAULT_MOOD);
    window.localStorage.removeItem("mindmirror_token");
}

async function loadDashboard() {
    const [dashboard, journals] = await Promise.all([
        api("/api/dashboard"),
        api("/api/journals"),
    ]);

    state.dashboard = dashboard;
    state.journals = (journals.journals || []).slice().sort((left, right) => Number(right.createdAt || 0) - Number(left.createdAt || 0));
    renderApp();
}

function renderApp() {
    if (!state.dashboard) {
        return;
    }

    const dashboard = state.dashboard || {};
    const userName = state.user?.name || "Guest User";
    const modelMode = dashboard.modelMode || (state.config?.hasHuggingFaceToken ? "Hugging Face live models" : "Local heuristic fallback");

    elements.userChip.textContent = userName;
    elements.modelChip.classList.add("hidden");
    elements.sidebarUserName.textContent = userName;
    elements.sidebarAvatar.textContent = buildInitials(userName);
    elements.syncPill.textContent = state.config?.hasHuggingFaceToken ? "LIVE SYNC ACTIVE" : "INSIGHT SYNC ACTIVE";
    renderInsightsHeaderPills(userName, modelMode);
    renderDashboardView();
    renderInsightsView();
    renderTimelineView();
    renderViewState();
}

function renderInsightsHeaderPills(userName, modelMode) {
    elements.insightsHeaderPills.innerHTML = `
        <span class="soft-pill soft-pill-muted">${escapeHtml(userName)}</span>
        <button type="button" class="ghost-button compact" data-view-link="dashboard">Back to Dashboard</button>
    `;
}

function renderDashboardView() {
    const dashboard = state.dashboard || {};
    const metrics = dashboard.metrics || {};
    const weeklyMood = dashboard.weeklyMood || {};
    const latestEntry = state.journals[0] || null;
    const firstName = firstToken(state.user?.name || "there");

    elements.dashboardGreeting.textContent = `Welcome back, ${firstName}`;
    elements.dashboardSubtitle.textContent = buildDashboardSubtitle(metrics, weeklyMood);
    elements.dashboardBannerTitle.textContent = buildBannerTitle(latestEntry, weeklyMood);
    elements.dashboardBannerCopy.textContent = buildBannerCopy(dashboard, latestEntry, weeklyMood);

    renderDashboardStats(metrics, weeklyMood);
    renderLineChart(elements.dashboardWaveform, dashboard.waveform || [], {
        key: "dashboard-waveform",
        height: 280,
        emptyMessage: "Your waveform appears after the first journal entry.",
    });
    renderDashboardInsights(dashboard, weeklyMood);
    renderLatestEntryCard(latestEntry);
    renderWeeklyTracker(weeklyMood, dashboard);
}

function renderDashboardStats(metrics, weeklyMood) {
    const averageMood = Number(metrics.averageMood || 0);
    const weeklyDays = Number(weeklyMood.completionCount || 0);
    const cards = [
        {
            icon: ":)",
            label: "Avg Mood",
            value: describeAverageMood(averageMood),
            note: averageMood ? describeAverageMoodLine(averageMood) : "Waiting for your first entry",
            tone: averageMood >= 60 ? "positive" : "warning",
        },
        {
            icon: "[]",
            label: "Journal Days",
            value: `${weeklyDays}/7`,
            note: weeklyDays >= 4 ? "Strong weekly consistency" : "Capture more days for stronger insights",
            tone: weeklyDays >= 4 ? "positive" : "warning",
        },
        {
            icon: "zZ",
            label: "Sleep",
            value: metrics.averageSleep ? `${metrics.averageSleep}h` : "0h",
            note: Number(metrics.averageSleep || 0) >= 7 ? "Recovery baseline looks healthy" : "Sleep may be shaping mood stability",
            tone: Number(metrics.averageSleep || 0) >= 7 ? "positive" : "warning",
        },
        {
            icon: "+",
            label: "Activity",
            value: metrics.averageActivity ? `${metrics.averageActivity}m` : "0m",
            note: Number(metrics.averageActivity || 0) >= 30 ? "Movement rhythm is supporting mood" : "More movement could improve regulation",
            tone: Number(metrics.averageActivity || 0) >= 30 ? "positive" : "warning",
        },
    ];

    elements.dashboardStatGrid.innerHTML = cards.map((card) => `
        <article class="stat-card">
            <div class="stat-card-icon">${escapeHtml(card.icon)}</div>
            <span class="micro-label">${escapeHtml(card.label)}</span>
            <strong>${escapeHtml(card.value)}</strong>
            <p class="stat-card-trend ${escapeHtml(card.tone)}">${escapeHtml(card.note)}</p>
        </article>
    `).join("");
}

function renderDashboardInsights(dashboard, weeklyMood) {
    const patterns = Array.isArray(dashboard.patterns) ? dashboard.patterns : [];
    const cards = [
        {
            label: "Self-awareness nudge",
            title: "Calibrate gently",
            copy: dashboard.nudge || "Keep journaling so Mind Mirror can turn your recent rhythm into clearer nudges.",
            icon: "AI",
        },
        {
            label: "Reflective prompt",
            title: "Next reflective question",
            copy: dashboard.reflectivePrompt || "A reflective prompt will appear here after your next journal analysis.",
            icon: "RP",
        },
        {
            label: "Pattern recognition",
            title: "Observed pattern",
            copy: patterns[0] || weeklyMood.summary || "Patterns will strengthen as more entries build out your timeline.",
            icon: "PT",
        },
    ];

    elements.dashboardAiCards.innerHTML = cards.map((card) => `
        <article class="ai-card">
            <div class="ai-card-icon">${escapeHtml(card.icon)}</div>
            <p class="micro-label">${escapeHtml(card.label)}</p>
            <h3>${escapeHtml(card.title)}</h3>
            <p>${escapeHtml(card.copy)}</p>
        </article>
    `).join("");
}

function renderLatestEntryCard(entry) {
    if (!entry) {
        elements.dashboardLatestEntry.innerHTML = `
            <p class="micro-label">Last entry</p>
            <h3>Your story starts here</h3>
            <p class="latest-entry-copy">Add your first journal entry and Mind Mirror will generate a live emotional timeline, weekly tracker, and AI insights.</p>
            <button type="button" class="inline-link" data-open-journal="true">Create first entry</button>
        `;
        return;
    }

    const title = entry.title || "Latest reflection";
    const excerpt = trimText(entry.content || entry.insight || "", 150);
    elements.dashboardLatestEntry.innerHTML = `
        <span class="latest-entry-label">Last entry</span>
        <h3>${escapeHtml(title)}</h3>
        <p class="latest-entry-quote">"${escapeHtml(excerpt)}"</p>
        <p class="latest-entry-meta">${escapeHtml(formatDateTime(entry.createdAt))}</p>
        <button type="button" class="inline-link" data-entry-open="timeline" data-entry-id="${escapeHtml(entry.id)}">Read full entry -></button>
    `;
}

function renderWeeklyTracker(weeklyMood, dashboard) {
    const days = weeklyMood.days || [];
    const completionCount = Number(weeklyMood.completionCount || days.filter((day) => day.hasEntry).length);
    elements.weeklyProgressPill.textContent = `${completionCount}/7 journal days`;
    elements.weeklySummary.textContent = weeklyMood.summary || dashboard.weeklySummary || "";
    renderWeeklySummaryPills(Array.isArray(weeklyMood.chips) ? weeklyMood.chips : (dashboard.weeklySummaryPills || []));

    if (!days.length) {
        elements.weeklyMoodGrid.innerHTML = "";
        setMessage(elements.weeklyMoodMessage, "Journal entries are stored automatically. Add today's reflection to begin the weekly tracker.", "");
        renderWeeklyBarChart(elements.weeklyMoodGraph, []);
        return;
    }

    elements.weeklyMoodGrid.innerHTML = days.map((day) => {
        const hasEntry = Boolean(day.hasEntry);
        const moodLabel = hasEntry ? friendlyDisplayMoodLabel(day.mood) : "No entry";
        return `
            <article class="weekly-story-card ${hasEntry ? "is-filled" : ""} ${day.isToday ? "is-today" : ""}">
                <div class="weekly-story-top">
                    <div class="weekly-day-label">
                        <strong>${escapeHtml(day.dayShort)}</strong>
                        <span>${escapeHtml(day.dayFull)} ${escapeHtml(day.dayNumber)}</span>
                    </div>
                    <span class="weekly-score ${hasEntry ? "" : "is-empty"}">${hasEntry ? describeWeeklyDayStatus(day) : "Pending"}</span>
                </div>
                <div class="weekly-mood-block">
                    <div class="weekly-mood-title">${escapeHtml(moodLabel)}</div>
                    <div class="weekly-mood-caption">${escapeHtml(buildWeeklySignalSummary(day))}</div>
                </div>
                <div class="weekly-story-meta">${escapeHtml(hasEntry ? `${day.entryCount} ${pluralize(day.entryCount, "entry", "entries")}` : "Add one journal entry")}</div>
                <p class="weekly-entry-snippet">${escapeHtml(hasEntry ? trimText(day.snippet || "", 52) : "This day will fill in automatically.")}</p>
            </article>
        `;
    }).join("");

    let message = "Journal entries are stored automatically. Add today's reflection to begin the weekly tracker.";
    let type = "";
    if (completionCount === 7) {
        message = "All seven days are captured. Your weekly reflection arc is fully formed.";
        type = "success";
    } else if (completionCount > 0) {
        message = `${completionCount} of 7 days are grounded in journal entries. Each new reflection sharpens the weekly story.`;
    }
    setMessage(elements.weeklyMoodMessage, message, type);
    renderWeeklyBarChart(elements.weeklyMoodGraph, weeklyMood.graph || []);
}
function renderInsightsView() {
    const dashboard = state.dashboard || {};
    renderEmotionProfile(dashboard.emotionProfile || []);
    elements.reflectivePrompt.textContent = dashboard.reflectivePrompt || "A reflective prompt will appear here after your first journal analysis.";
    elements.awarenessNudge.textContent = dashboard.nudge || "A grounded nudge will appear here once Mind Mirror has enough context.";
    renderSentimentMix(dashboard.sentimentMix || {});
    renderPatterns(filterPatternsForSearch(dashboard.patterns || []));
    renderLineChart(elements.insightsWaveform, dashboard.waveform || [], {
        key: "insights-waveform",
        height: 340,
        emptyMessage: "Your dynamic mood waveform appears after the first journal analysis.",
    });
}

function renderTimelineView() {
    const filteredEntries = getFilteredTimelineEntries();
    renderTimelineFilters();
    renderTimelineList(filteredEntries);
    renderTimelineHighlight(filteredEntries);
    renderTimelineTags(filteredEntries);
    renderTimelineMiniWave(filteredEntries);
}

function renderTimelineFilters() {
    elements.timelineFilters.innerHTML = TIMELINE_FILTERS.map((filter) => `
        <button type="button" class="filter-chip ${state.timelineFilter === filter.id ? "active" : ""}" data-timeline-filter="${escapeHtml(filter.id)}">${escapeHtml(filter.label)}</button>
    `).join("");
}

function renderTimelineList(filteredEntries) {
    if (!filteredEntries.length) {
        elements.timelineList.innerHTML = '<div class="empty-state">No entries match this search yet. Try a different search term or add a new reflection.</div>';
        elements.timelineLoadMore.classList.add("hidden");
        return;
    }

    const visibleEntries = filteredEntries.slice(0, state.timelineVisibleCount);
    elements.timelineList.innerHTML = visibleEntries.map((entry, index) => {
        const sideClass = index % 2 === 0 ? "is-left" : "is-right";
        const focusClass = state.focusEntryId && state.focusEntryId === entry.id ? " is-focus" : "";
        return `
            <article class="timeline-entry ${sideClass}${focusClass}" data-entry-card-id="${escapeHtml(entry.id)}">
                <div class="timeline-entry-top">
                    <div>
                        <div class="timeline-entry-date">${escapeHtml(formatLongDate(entry.createdAt))}</div>
                        <h3>${escapeHtml(entry.title || deriveTimelineTitle(entry))}</h3>
                    </div>
                    <span class="timeline-entry-label">${escapeHtml(describeEntrySnapshot(entry))}</span>
                </div>
                <p class="timeline-entry-copy">${escapeHtml(trimText(entry.content || entry.insight || "", 220))}</p>
                <div class="timeline-entry-pills">
                    <span class="entry-pill">${escapeHtml(friendlyDisplayMoodLabel(entry.mood))}</span>
                    <span class="entry-pill">${escapeHtml(titleCase(entry.sentimentLabel || "neutral"))}</span>
                    <span class="entry-pill">Sleep ${escapeHtml(String(entry.sleepHours || 0))}h</span>
                    <span class="entry-pill">Activity ${escapeHtml(String(entry.activityMinutes || 0))}m</span>
                </div>
                <div class="timeline-entry-bottom">
                    <span class="timeline-entry-data">${escapeHtml(entry.insight || "Emotional pattern tracked successfully.")}</span>
                    <button type="button" class="inline-link" data-entry-open="timeline" data-entry-id="${escapeHtml(entry.id)}">Focus entry</button>
                </div>
            </article>
        `;
    }).join("");

    elements.timelineLoadMore.classList.toggle("hidden", filteredEntries.length <= state.timelineVisibleCount);
}

function renderTimelineHighlight(filteredEntries) {
    const entries = filteredEntries.length ? filteredEntries : state.journals;
    const streak = computeStabilityStreak(entries);
    const moodDelta = computeMoodDelta(entries);
    const weeklySummary = state.dashboard?.weeklyMood?.summary || "Mind Mirror is watching for the weekly emotional throughline in your entries.";
    const streakWidth = Math.max(12, Math.min(100, streak * 14));
    elements.timelineHighlightCard.innerHTML = `
        <p class="micro-label">Weekly highlights</p>
        <span class="highlight-kicker">${escapeHtml(describeTrendLabel(moodDelta))}</span>
        <h3>Stability Streak</h3>
        <div class="highlight-metric">${escapeHtml(String(streak))} Days</div>
        <div class="highlight-track"><span style="width:${streakWidth}%"></span></div>
        <p class="highlight-copy">${escapeHtml(weeklySummary)}</p>
    `;
}

function renderTimelineTags(filteredEntries) {
    const tags = extractTags(filteredEntries.length ? filteredEntries : state.journals);
    if (!tags.length) {
        elements.timelineTagList.innerHTML = '<span class="tag-pill">#FirstEntry</span>';
        return;
    }
    elements.timelineTagList.innerHTML = tags.map((tag) => `<span class="tag-pill">${escapeHtml(tag)}</span>`).join("");
}

function renderTimelineMiniWave(filteredEntries) {
    const source = filteredEntries.length ? filteredEntries : state.journals;
    const points = source
        .slice(0, 8)
        .reverse()
        .map((entry) => ({ label: formatShortDate(entry.createdAt), score: Number(entry.moodScore || 0) }));
    renderSparkLine(elements.timelineMiniWave, points, {
        key: "timeline-mini-wave",
        emptyMessage: "Your activity correlation curve appears once more entries are available.",
    });
}

function renderEmotionProfile(profile) {
    if (!profile.length) {
        elements.emotionProfile.innerHTML = '<div class="empty-state">Emotion trends appear once entries are analyzed.</div>';
        return;
    }

    elements.emotionProfile.innerHTML = profile.map((item) => `
        <div class="emotion-row">
            <div class="emotion-row-head">
                <strong>${escapeHtml(item.label)}</strong>
                <span>${escapeHtml(String(item.value))}%</span>
            </div>
            <div class="progress-track">
                <div class="progress-fill" style="width:${Math.min(Number(item.value), 100)}%"></div>
            </div>
        </div>
    `).join("");
}

function renderSentimentMix(mix) {
    const items = [
        ["Positive", mix.positive ?? 0],
        ["Neutral", mix.neutral ?? 0],
        ["Negative", mix.negative ?? 0],
    ];
    elements.sentimentMix.innerHTML = items.map(([label, value]) => `
        <span class="sentiment-pill">${escapeHtml(label)}: ${escapeHtml(String(value))}</span>
    `).join("");
}

function renderPatterns(patterns) {
    if (!patterns.length) {
        elements.patternList.innerHTML = "<li>No notable patterns yet.</li>";
        return;
    }
    elements.patternList.innerHTML = patterns.map((pattern) => `<li>${escapeHtml(pattern)}</li>`).join("");
}

function renderWeeklySummaryPills(pills) {
    elements.weeklySummaryPills.innerHTML = pills
        .map((pill) => formatSummaryChip(pill))
        .map((pill) => `<span class="soft-pill soft-pill-muted">${escapeHtml(pill)}</span>`)
        .join("");
}

function handleTimelineLoadMore() {
    state.timelineVisibleCount += 4;
    renderTimelineView();
}

async function handleJournalSubmit(event) {
    event.preventDefault();
    if (state.isListening && state.speechRecognition) {
        state.speechManualStop = true;
        state.speechRecognition.stop();
    }
    setMessage(elements.journalMessage, "Analyzing your journal through Mind Mirror...", "");

    const content = elements.journalContent.value.trim();

    try {
        const detectedMood = await resolveMoodForSubmission(content);
        await api("/api/journals", {
            method: "POST",
            body: {
                title: elements.journalTitle.value.trim(),
                content,
                mood: state.moodManualOverride ? state.selectedMood : detectedMood,
                sleepHours: Number(elements.sleepHours.value || 0),
                activityMinutes: Number(elements.activityMinutes.value || 0),
            },
        });

        elements.journalTitle.value = "";
        elements.journalContent.value = "";
        resetJournalMoodAutomation();
        setMood(DEFAULT_MOOD);
        setMessage(elements.journalMessage, "Journal analyzed and saved.", "success");
        await loadDashboard();
        setActiveView("dashboard");
        window.scrollTo({ top: 0, behavior: "smooth" });
    } catch (error) {
        setMessage(elements.journalMessage, error.message || "Unable to analyze the journal entry.", "error");
    }
}

function setupSpeechRecognition() {
    const SpeechRecognition = window.SpeechRecognition || window.webkitSpeechRecognition;
    if (!SpeechRecognition) {
        state.speechSupported = false;
        elements.speechToggle.disabled = true;
        elements.speechToggle.textContent = "Voice input unavailable";
        setSpeechStatus("Speech to text works in supported Chrome and Edge browsers.", "");
        return;
    }

    const recognition = new SpeechRecognition();
    recognition.continuous = true;
    recognition.interimResults = true;
    recognition.lang = "en-US";

    recognition.addEventListener("start", () => {
        state.isListening = true;
        renderSpeechUi();
        setSpeechStatus("Listening... speak naturally and the transcript will be added below.", "success");
    });

    recognition.addEventListener("result", (event) => {
        let finalTranscript = "";
        let interimTranscript = "";
        for (let index = event.resultIndex; index < event.results.length; index += 1) {
            const transcript = event.results[index][0].transcript.trim();
            if (!transcript) {
                continue;
            }
            if (event.results[index].isFinal) {
                finalTranscript += `${transcript} `;
            } else {
                interimTranscript += `${transcript} `;
            }
        }
        if (finalTranscript.trim()) {
            appendTranscript(finalTranscript.trim());
        }
        if (interimTranscript.trim()) {
            setSpeechStatus(`Listening: ${interimTranscript.trim()}`, "");
        }
    });

    recognition.addEventListener("error", (event) => {
        state.isListening = false;
        renderSpeechUi();
        setSpeechStatus(mapSpeechError(event.error), "error");
        state.speechManualStop = false;
    });

    recognition.addEventListener("end", () => {
        state.isListening = false;
        renderSpeechUi();
        if (state.speechManualStop) {
            setSpeechStatus("Voice input stopped.", "");
        } else {
            setSpeechStatus("Voice input ended. Tap the mic again if you want to continue.", "");
        }
        state.speechManualStop = false;
    });

    state.speechRecognition = recognition;
    state.speechSupported = true;
    renderSpeechUi();
    setSpeechStatus("Tap the mic to dictate your journal entry.", "");
}

function toggleSpeechRecognition() {
    if (!state.speechSupported || !state.speechRecognition) {
        setSpeechStatus("Speech to text is not available in this browser.", "error");
        return;
    }

    if (state.isListening) {
        state.speechManualStop = true;
        state.speechRecognition.stop();
        return;
    }

    try {
        state.speechManualStop = false;
        state.speechRecognition.start();
    } catch (error) {
        setSpeechStatus("Voice input could not start. Check microphone permission and try again.", "error");
    }
}

function renderSpeechUi() {
    elements.speechToggle.disabled = !state.speechSupported;
    elements.speechToggle.classList.toggle("is-recording", state.isListening);
    elements.speechToggle.textContent = state.isListening ? "Stop voice input" : "Start voice input";
}

function appendTranscript(transcript) {
    const existing = elements.journalContent.value.trimEnd();
    const separator = existing.length === 0 ? "" : "\n";
    elements.journalContent.value = `${existing}${separator}${transcript}`.trim();
    elements.journalContent.dispatchEvent(new Event("input", { bubbles: true }));
}

function setSpeechStatus(text, type) {
    setMessage(elements.speechStatus, text, type);
}

function mapSpeechError(errorCode) {
    switch (errorCode) {
        case "not-allowed":
        case "service-not-allowed":
            return "Microphone permission was blocked. Allow mic access and try again.";
        case "no-speech":
            return "No speech was detected. Try again and speak a little closer to the microphone.";
        case "audio-capture":
            return "No microphone was found. Connect one and try again.";
        case "network":
            return "Speech recognition hit a network issue. Please try again.";
        default:
            return "Voice input ran into an issue. Please try again.";
    }
}
function showAuth() {
    elements.authScreen.classList.remove("hidden");
    elements.dashboardScreen.classList.add("hidden");
}

function showDashboard() {
    elements.authScreen.classList.add("hidden");
    elements.dashboardScreen.classList.remove("hidden");
}

function setMessage(node, text, type) {
    node.textContent = text;
    node.classList.remove("error", "success");
    if (type) {
        node.classList.add(type);
    }
}

function getFilteredTimelineEntries() {
    return state.journals.filter((entry) => {
        if (!matchesTimelineFilter(entry)) {
            return false;
        }
        if (!state.searchQuery) {
            return true;
        }
        const haystack = [
            entry.title,
            entry.content,
            entry.insight,
            entry.prompt,
            entry.nudge,
            entry.sentimentLabel,
            entry.dominantEmotion,
            entry.mood,
        ].join(" ").toLowerCase();
        return haystack.includes(state.searchQuery.toLowerCase());
    });
}

function matchesTimelineFilter(entry) {
    switch (state.timelineFilter) {
        case "steady":
            return entry.mood === "steady" || entry.sentimentLabel === "neutral";
        case "neutral":
            return entry.sentimentLabel === "neutral";
        case "high-energy":
            return entry.mood === "good" || entry.mood === "energized";
        default:
            return true;
    }
}

function filterPatternsForSearch(patterns) {
    if (!state.searchQuery) {
        return patterns;
    }
    const query = state.searchQuery.toLowerCase();
    return patterns.filter((pattern) => String(pattern).toLowerCase().includes(query));
}

function buildDashboardSubtitle(metrics, weeklyMood) {
    const averageMood = Number(metrics.averageMood || 0);
    const journalDays = Number(weeklyMood.completionCount || 0);
    if (averageMood >= 72) {
        return `Your emotional wellness is looking uplifted today. ${journalDays}/7 journal days are already captured this week.`;
    }
    if (averageMood >= 56) {
        return `Your emotional wellness is looking stable today. ${journalDays}/7 journal days are building your weekly reflection.`;
    }
    if (journalDays === 0) {
        return "Start with one journal entry today and Mind Mirror will begin your weekly emotional storyline.";
    }
    return "Your recent pattern suggests a softer day. Journaling now can help ground what is shifting.";
}

function buildBannerTitle(latestEntry, weeklyMood) {
    if (!latestEntry) {
        return "Start your first reflection";
    }
    if (Number(weeklyMood.completionCount || 0) < 3) {
        return "Reflect while the week is still taking shape";
    }
    return Number(latestEntry.moodScore || 0) >= 60 ? "Keep your emotional momentum going" : "Pause and capture what today feels like";
}

function buildBannerCopy(dashboard, latestEntry, weeklyMood) {
    return dashboard.reflectivePrompt
        || weeklyMood.summary
        || latestEntry?.prompt
        || "Capture one more reflection to sharpen your weekly emotional story.";
}

function buildWeeklySignalSummary(day) {
    if (!day?.hasEntry) {
        return "Add one reflection to fill this day.";
    }

    const descriptors = [];
    if (day.mood) {
        descriptors.push(friendlyDisplayMoodLabel(day.mood));
    }
    if (day.dominantEmotion) {
        descriptors.push(`${titleCase(day.dominantEmotion)} emotion`);
    }
    if (day.sentimentLabel) {
        descriptors.push(`${titleCase(day.sentimentLabel)} tone`);
    }
    return descriptors.slice(0, 2).join(" / ");
}

function describeAverageMood(score) {
    if (score >= 82) {
        return "Elevated";
    }
    if (score >= 68) {
        return "Lifted";
    }
    if (score >= 52) {
        return "Calm";
    }
    if (score >= 38) {
        return "Rebuilding";
    }
    return "Strained";
}

function describeAverageMoodLine(score) {
    if (score >= 82) {
        return "Your recent entries feel bright, open, and emotionally well-supported.";
    }
    if (score >= 68) {
        return "Your recent entries feel mostly positive with a healthy emotional baseline.";
    }
    if (score >= 52) {
        return "Your recent entries feel fairly steady, balanced, and grounded.";
    }
    if (score >= 38) {
        return "Your recent entries suggest a softer phase with recovery still building.";
    }
    return "Your recent entries feel heavy right now, so gentler days may help.";
}

function describeWeeklyDayStatus(day) {
    if (!day || !day.hasEntry) {
        return "Pending";
    }
    return day.isToday ? "Today" : "Logged";
}

function describeEntrySnapshot(entry) {
    const score = Number(entry?.moodScore || 0);
    if (score >= 78) {
        return "Bright day";
    }
    if (score >= 60) {
        return "Steady day";
    }
    if (score >= 45) {
        return "Reflective day";
    }
    if (score >= 32) {
        return "Heavier day";
    }
    return "Needs gentleness";
}

function describeTrendLabel(delta) {
    if (delta >= 8) {
        return "Gentle uplift";
    }
    if (delta >= 2) {
        return "Slight lift";
    }
    if (delta <= -8) {
        return "Needs extra care";
    }
    if (delta <= -2) {
        return "More variation";
    }
    return "Holding steady";
}

function formatSummaryChip(pill) {
    const text = String(pill || "").trim();
    const match = text.match(/^Avg mood\s+(\d+(?:\.\d+)?)\/100$/i);
    if (match) {
        return `Avg mood ${describeAverageMood(Number(match[1]))}`;
    }
    return text;
}

function friendlyJournalMoodLabel(mood) {
    return MOOD_META[normalizeMoodValue(mood)]?.journalLabel || "Good";
}

function friendlyDisplayMoodLabel(mood) {
    return MOOD_META[normalizeMoodValue(mood)]?.displayLabel || "Good";
}

function deriveTimelineTitle(entry) {
    const moodTitle = friendlyDisplayMoodLabel(entry.mood);
    const emotionTitle = titleCase(entry.dominantEmotion || "neutral");
    return `${moodTitle} and ${emotionTitle}`;
}

function renderLineChart(target, rawPoints, options = {}) {
    if (!target) {
        return;
    }
    const points = Array.isArray(rawPoints) ? rawPoints.filter((point) => Number.isFinite(Number(point.score))) : [];
    if (!points.length) {
        target.innerHTML = `<div class="chart-empty">${escapeHtml(options.emptyMessage || "Chart data appears after your first entry.")}</div>`;
        return;
    }

    const width = options.width || 780;
    const height = options.height || 300;
    const padding = 34;
    const graphHeight = height - padding * 2;
    const graphWidth = width - padding * 2;
    const step = points.length === 1 ? 0 : graphWidth / (points.length - 1);
    const key = sanitizeKey(options.key || "line-chart");

    const coordinates = points.map((point, index) => {
        const x = padding + step * index;
        const y = padding + ((100 - Number(point.score)) / 100) * graphHeight;
        return {
            x,
            y,
            score: Number(point.score),
            label: point.date || point.label || point.createdLabel || "",
        };
    });

    const linePoints = coordinates.map((point) => `${point.x},${point.y}`).join(" ");
    const areaPoints = `${padding},${height - padding} ${linePoints} ${padding + graphWidth},${height - padding}`;
    const guides = [20, 40, 60, 80].map((value) => {
        const y = padding + ((100 - value) / 100) * graphHeight;
        return `<line x1="${padding}" y1="${y}" x2="${padding + graphWidth}" y2="${y}"></line>`;
    }).join("");

    const labels = coordinates.map((point) => `
        <circle class="wave-point" cx="${point.x}" cy="${point.y}" r="5"></circle>
        <text class="chart-text" x="${point.x}" y="${height - 12}" text-anchor="middle">${escapeHtml(point.label)}</text>
    `).join("");

    target.innerHTML = `
        <svg viewBox="0 0 ${width} ${height}" role="img" aria-label="Emotional waveform chart">
            <defs>
                <linearGradient id="${key}-stroke" x1="0%" y1="0%" x2="100%" y2="0%">
                    <stop offset="0%" stop-color="#3b88ff"></stop>
                    <stop offset="100%" stop-color="#7b61ff"></stop>
                </linearGradient>
                <linearGradient id="${key}-fill" x1="0%" y1="0%" x2="0%" y2="100%">
                    <stop offset="0%" stop-color="rgba(59,136,255,0.28)"></stop>
                    <stop offset="100%" stop-color="rgba(59,136,255,0.02)"></stop>
                </linearGradient>
            </defs>
            <g class="wave-grid">${guides}</g>
            <polygon class="wave-area" fill="url(#${key}-fill)" points="${areaPoints}"></polygon>
            <polyline class="wave-line" stroke="url(#${key}-stroke)" points="${linePoints}"></polyline>
            ${labels}
        </svg>
    `;
}

function renderWeeklyBarChart(target, graph) {
    if (!target) {
        return;
    }
    if (!Array.isArray(graph) || !graph.length || !graph.some((point) => point.hasEntry)) {
        target.innerHTML = '<div class="chart-empty">Your weekly reflection graph will appear after the first journal entry of the week.</div>';
        return;
    }

    const width = 520;
    const height = 280;
    const padding = 28;
    const chartHeight = 160;
    const barWidth = 42;
    const gap = 24;
    const startX = padding + 8;

    const bars = graph.map((point, index) => {
        const hasEntry = Boolean(point.hasEntry);
        const score = hasEntry ? Number(point.score || 0) : 0;
        const barHeight = hasEntry ? Math.max(18, (score / 100) * chartHeight) : 18;
        const x = startX + index * (barWidth + gap);
        const y = padding + (chartHeight - barHeight);
        return `
            <rect class="bar-track ${hasEntry ? "" : "is-empty"}" x="${x}" y="${padding}" width="${barWidth}" height="${chartHeight}" rx="18"></rect>
            <rect class="bar-fill ${hasEntry ? "" : "is-empty"}" x="${x}" y="${y}" width="${barWidth}" height="${barHeight}" rx="18"></rect>
            <text class="chart-text" x="${x + (barWidth / 2)}" y="${padding + chartHeight + 24}" text-anchor="middle">${escapeHtml(point.label)}</text>
        `;
    }).join("");

    target.innerHTML = `
        <svg viewBox="0 0 ${width} ${height}" role="img" aria-label="Weekly reflection graph">
            <defs>
                <linearGradient id="barGradient" x1="0%" y1="100%" x2="0%" y2="0%">
                    <stop offset="0%" stop-color="#2a75ea"></stop>
                    <stop offset="100%" stop-color="#7b61ff"></stop>
                </linearGradient>
            </defs>
            ${bars}
        </svg>
    `;
}

function renderSparkLine(target, rawPoints, options = {}) {
    if (!target) {
        return;
    }
    const points = Array.isArray(rawPoints) ? rawPoints.filter((point) => Number.isFinite(Number(point.score))) : [];
    if (!points.length) {
        target.innerHTML = `<div class="chart-empty">${escapeHtml(options.emptyMessage || "A mini wave appears here once more data exists.")}</div>`;
        return;
    }

    const width = 420;
    const height = 180;
    const padding = 18;
    const graphHeight = height - padding * 2;
    const graphWidth = width - padding * 2;
    const step = points.length === 1 ? 0 : graphWidth / (points.length - 1);
    const key = sanitizeKey(options.key || "spark-line");
    const coordinates = points.map((point, index) => {
        const x = padding + step * index;
        const y = padding + ((100 - Number(point.score)) / 100) * graphHeight;
        return { x, y };
    });
    const linePoints = coordinates.map((point) => `${point.x},${point.y}`).join(" ");

    target.innerHTML = `
        <svg viewBox="0 0 ${width} ${height}" role="img" aria-label="Mood map sparkline">
            <defs>
                <linearGradient id="${key}-spark" x1="0%" y1="0%" x2="100%" y2="0%">
                    <stop offset="0%" stop-color="#2a75ea"></stop>
                    <stop offset="100%" stop-color="#3db8ff"></stop>
                </linearGradient>
            </defs>
            <polyline class="wave-line" stroke="url(#${key}-spark)" points="${linePoints}"></polyline>
        </svg>
    `;
}

function computeStabilityStreak(entries) {
    let streak = 0;
    for (const entry of entries) {
        if (Number(entry.moodScore || 0) >= 58) {
            streak += 1;
        } else {
            break;
        }
    }
    return streak;
}

function computeMoodDelta(entries) {
    if (entries.length < 2) {
        return 0;
    }
    const recent = entries.slice(0, 3);
    const previous = entries.slice(3, 6);
    const recentAverage = recent.reduce((sum, entry) => sum + Number(entry.moodScore || 0), 0) / recent.length;
    const previousAverage = previous.length
        ? previous.reduce((sum, entry) => sum + Number(entry.moodScore || 0), 0) / previous.length
        : 58;
    return Math.round(recentAverage - previousAverage);
}

function extractTags(entries) {
    const tagMap = [
        { tag: "#DeepWork", pattern: /focus|deep work|productive|project|deadline/i },
        { tag: "#Anxiety", pattern: /anxious|anxiety|worried|panic|stress/i },
        { tag: "#Sleep", pattern: /sleep|rest|tired|bed|awake/i },
        { tag: "#Meditation", pattern: /meditation|breathe|breathing|mindful/i },
        { tag: "#Movement", pattern: /walk|run|gym|exercise|activity/i },
        { tag: "#Friendship", pattern: /friend|friends|social|conversation/i },
        { tag: "#Family", pattern: /family|parent|home/i },
        { tag: "#Creativity", pattern: /creative|design|build|hackathon|idea/i },
    ];

    const counts = new Map();
    entries.slice(0, 12).forEach((entry) => {
        const text = `${entry.title || ""} ${entry.content || ""}`;
        tagMap.forEach((candidate) => {
            if (candidate.pattern.test(text)) {
                counts.set(candidate.tag, (counts.get(candidate.tag) || 0) + 1);
            }
        });
    });

    return Array.from(counts.entries())
        .sort((left, right) => right[1] - left[1])
        .slice(0, 6)
        .map(([tag]) => tag);
}

function scrollFocusedTimelineEntryIntoView() {
    if (!state.focusEntryId) {
        return;
    }
    const node = document.querySelector(`[data-entry-card-id="${state.focusEntryId}"]`);
    if (node) {
        node.scrollIntoView({ behavior: "smooth", block: "center" });
    }
}

async function api(path, options = {}) {
    const { method = "GET", body, auth = true } = options;
    const headers = {
        "Content-Type": "application/json",
    };

    if (auth && state.token) {
        headers.Authorization = `Bearer ${state.token}`;
    }

    const response = await fetch(path, {
        method,
        headers,
        body: body === undefined ? undefined : JSON.stringify(body),
    });

    let payload = {};
    try {
        payload = await response.json();
    } catch (error) {
        payload = {};
    }

    if (!response.ok) {
        throw new Error(payload.error || "Request failed.");
    }

    return payload;
}

function buildInitials(name) {
    return String(name || "MM")
        .split(/\s+/)
        .filter(Boolean)
        .slice(0, 2)
        .map((part) => part.charAt(0).toUpperCase())
        .join("") || "MM";
}

function firstToken(value) {
    return String(value || "there").trim().split(/\s+/)[0] || "there";
}

function formatDateTime(timestamp) {
    if (!timestamp) {
        return "Recently";
    }
    return new Intl.DateTimeFormat("en-US", {
        month: "short",
        day: "numeric",
        hour: "numeric",
        minute: "2-digit",
    }).format(new Date(Number(timestamp)));
}

function formatLongDate(timestamp) {
    if (!timestamp) {
        return "Recent entry";
    }
    return new Intl.DateTimeFormat("en-US", {
        month: "short",
        day: "numeric",
        year: "numeric",
    }).format(new Date(Number(timestamp)));
}

function formatShortDate(timestamp) {
    if (!timestamp) {
        return "Today";
    }
    return new Intl.DateTimeFormat("en-US", {
        month: "short",
        day: "numeric",
    }).format(new Date(Number(timestamp)));
}

function sanitizeKey(value) {
    return String(value || "chart").replace(/[^a-z0-9_-]/gi, "-");
}

function titleCase(value) {
    const text = String(value || "").trim().toLowerCase();
    return text ? text.charAt(0).toUpperCase() + text.slice(1) : "";
}

function pluralize(value, singular, plural) {
    return Number(value) === 1 ? singular : plural;
}

function trimText(value, limit) {
    const text = String(value || "").trim();
    return text.length > limit ? `${text.slice(0, limit - 1)}...` : text;
}

function escapeHtml(value) {
    return String(value)
        .replaceAll("&", "&amp;")
        .replaceAll("<", "&lt;")
        .replaceAll(">", "&gt;")
        .replaceAll('"', "&quot;")
        .replaceAll("'", "&#39;");
}
