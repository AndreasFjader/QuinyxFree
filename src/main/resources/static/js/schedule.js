// Schedule page: the day, week and month views and the shift and absence dialogs, ported from the schedule mock.
// The server owns the data (/api/schedule, /api/shifts, /api/absences); this file renders it and edits one draft at a time.
(function () {
    'use strict';

    const root = document.getElementById('schedule');
    const API = root.dataset.api;
    const CSRF = { header: root.dataset.csrfHeader, token: root.dataset.csrfToken };
    const gridEl = document.getElementById('grid');
    const dlgRoot = document.getElementById('dlg-root');
    const toastEl = document.getElementById('toast');
    const VIEW = root.dataset.view;      // 'day' | 'week' | 'month'
    const ANCHOR = root.dataset.date;    // the day the view was opened on
    const BASE = root.dataset.api.replace(/\/api$/, '');

    const DAY_NAMES = ['Mon', 'Tue', 'Wed', 'Thu', 'Fri', 'Sat', 'Sun'];
    const LONG_DAYS = ['Monday', 'Tuesday', 'Wednesday', 'Thursday', 'Friday', 'Saturday', 'Sunday'];
    const MONTHS = ['January', 'February', 'March', 'April', 'May', 'June', 'July', 'August', 'September', 'October', 'November', 'December'];

    let week = null;      // ScheduleDto from the server: the days from–to of the current view
    let draft = null;     // the shift being created or edited
    let drag = null;      // an ongoing timeline drag
    let dialog = null;    // 'shift' | 'absence' | 'export' | null
    let saving = false;

    // ---------- small helpers ----------
    const esc = (s) => String(s == null ? '' : s).replace(/[&<>"']/g, (c) => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' }[c]));
    const mins = (t) => parseInt(t.slice(0, 2), 10) * 60 + parseInt(t.slice(3, 5), 10);
    const toT = (m) => { m = ((m % 1440) + 1440) % 1440; return String(Math.floor(m / 60)).padStart(2, '0') + ':' + String(m % 60).padStart(2, '0'); };
    const hrs = (a, b) => { let d = mins(b) - mins(a); if (d <= 0) d += 1440; return d / 60; };
    const breakMins = (sh) => (sh.breaks || []).reduce((a, b) => a + ((mins(b.end) - mins(b.start) + 1440) % 1440), 0);
    const fmtH = (h) => (Math.round(h * 10) / 10) + ' h';
    const parseDate = (iso) => { const [y, m, d] = iso.split('-').map(Number); return new Date(Date.UTC(y, m - 1, d)); };
    const isoDate = (dt) => dt.toISOString().slice(0, 10);
    const addDays = (iso, n) => { const d = parseDate(iso); d.setUTCDate(d.getUTCDate() + n); return isoDate(d); };
    const inView = (iso) => iso >= week.from && iso <= week.to;
    const dayLink = (iso) => BASE + '/schedule?view=day&date=' + iso;
    const paidHours = (sh) => hrs(sh.start, sh.end) - breakMins(sh) / 60;
    const plural = (n, one, many) => n + ' ' + (n === 1 ? one : many);
    const longDate = (iso) => { const d = parseDate(iso); return LONG_DAYS[(d.getUTCDay() + 6) % 7] + ' ' + d.getUTCDate() + ' ' + MONTHS[d.getUTCMonth()]; };
    const isoWeek = (iso) => {
        const d = parseDate(iso); const day = (d.getUTCDay() + 6) % 7; d.setUTCDate(d.getUTCDate() - day + 3);
        const firstThu = new Date(Date.UTC(d.getUTCFullYear(), 0, 4));
        return 1 + Math.round(((d - firstThu) / 86400000 - 3 + ((firstThu.getUTCDay() + 6) % 7)) / 7);
    };
    const emp = (id) => week.employees.find((e) => e.id === id);
    const tpl = (id) => week.templates.find((t) => t.id === id);
    // An employee's shifts on a day, earliest start first.
    const byStart = (a, b) => mins(a.start) - mins(b.start) || mins(a.end) - mins(b.end);
    const shiftsOn = (empId, date) => week.shifts.filter((s) => s.employeeId === empId && s.date === date).sort(byStart);
    const absencesOn = (empId, date) => week.absences.filter((a) => a.employeeId === empId && a.date === date);
    // Whole-day absences have no times; part-day ones (added from the schedule) have start and end like a shift.
    const wholeAbsOn = (empId, date) => absencesOn(empId, date).filter((a) => !a.start);
    const timedAbsOn = (empId, date) => absencesOn(empId, date).filter((a) => a.start).sort(byStart);
    const REASONS = [['SICK', 'Sickness'], ['VACATION', 'Vacation'], ['OTHER', 'Other']];
    const DAY = 86400000;
    const near = (a, b) => Math.abs(parseDate(a) - parseDate(b)) <= DAY;
    // A shift or part-day absence as [start, end] in minutes from midnight on `frame`; overnight runs past 1440.
    const spanIn = (it, frame) => {
        const s = Math.round((parseDate(it.date) - parseDate(frame)) / DAY) * 1440 + mins(it.start);
        return [s, s + hrs(it.start, it.end) * 60];
    };
    const absorbedText = (a) => (a.absorbed || []).map((w) => w.title + ' ' + w.start + '–' + w.end).join(', ');

    async function api(method, path, body) {
        const headers = { 'Accept': 'application/json' };
        if (body !== undefined) headers['Content-Type'] = 'application/json';
        if (method !== 'GET') headers[CSRF.header] = CSRF.token;
        const res = await fetch(API + path, { method, headers, body: body === undefined ? undefined : JSON.stringify(body), credentials: 'same-origin' });
        let json = null;
        try { json = await res.json(); } catch (_) { /* empty body */ }
        if (!res.ok) throw new Error((json && json.error) || 'Something went wrong (' + res.status + ')');
        return json;
    }

    let toastTimer;
    function toast(text) {
        toastEl.textContent = text;
        toastEl.classList.remove('hidden');
        clearTimeout(toastTimer);
        toastTimer = setTimeout(() => toastEl.classList.add('hidden'), 3500);
    }

    // ---------- the grid ----------
    async function load() {
        week = await api('GET', '/schedule?from=' + root.dataset.from + '&to=' + root.dataset.to);
        if (VIEW === 'day') renderDay();
        else if (VIEW === 'month') renderMonth();
        else renderWeek();
    }

    function setHeading(label, sub) {
        document.getElementById('week-label').textContent = label;
        document.getElementById('week-sub').textContent = sub;
    }

    const addEmployeeFoot = () => week.canEdit
        ? '<div class="g-foot"><a class="add-emp" href="' + BASE + '/users/new"><svg width="16" height="16" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" aria-hidden="true"><path d="M12 5v14M5 12h14"></path></svg>Add employee</a></div>'
        : '';

    const empCell = (e, hours, extra) => '<div class="g-emp"><div class="avatar t-' + e.tint + '">' + esc(e.initials) + '</div><div>'
        + '<div class="g-name">' + esc(e.name) + '</div><div class="g-meta">' + esc(e.role) + ' · ' + Math.round(hours) + ' h</div>'
        + (extra || '') + '</div></div>';

    const absChip = (a, who) => '<span class="abs-chip type-' + a.type.toLowerCase() + '"' + (who ? ' title="' + esc(who + ' · ' + a.label) + '"' : '') + '>'
        + (who ? esc(who.split(' ')[0]) + ' · ' : '') + esc(a.label) + '</span>';

    // ---------- day view: one timeline row per employee ----------
    function renderDay() {
        const day = week.from;
        const shifts = week.shifts.filter((s) => s.date === day).concat(week.absences.filter((a) => a.date === day && a.start));
        // The axis covers 07–19 and stretches to fit the day's shifts and absences; overnight ones stop at midnight.
        let lo = 7 * 60, hi = 19 * 60;
        shifts.forEach((s) => { const g = tlBase({ start: s.start, end: s.end, breaks: [] }); lo = Math.min(lo, g.s); hi = Math.max(hi, Math.min(g.e, 1440)); });
        lo = Math.floor(lo / 60) * 60; hi = Math.min(1440, Math.ceil(hi / 60) * 60);
        const pct = (m) => (Math.min(Math.max(m, lo), hi) - lo) / (hi - lo) * 100;
        let lines = '', labels = '';
        for (let h = lo; h <= hi; h += 60) {
            lines += '<span class="d-line" style="left:' + pct(h) + '%"></span>';
            if (h < hi) labels += '<span class="d-tick" style="left:' + pct(h) + '%">' + String(h / 60).padStart(2, '0') + ':00</span>';
        }
        const today = day === week.today;
        const head = '<div class="g-row d-row-grid g-head"><div class="g-emp g-emp-head">Employee</div><div class="d-axis' + (today ? ' today' : '') + '">' + labels + '</div></div>';

        let total = 0;
        const LANE = 48;  // px per shift lane: a 40px bar and an 8px gap
        const rows = week.employees.map((e) => {
            const list = shiftsOn(e.id, day);
            const abs = wholeAbsOn(e.id, day);
            // Shifts and part-day absences share the lanes, earliest start on top.
            const items = list.map((x) => ({ x })).concat(timedAbsOn(e.id, day).map((x) => ({ x, away: true }))).sort((p, q) => byStart(p.x, q.x));
            let track = lines;
            let h = 0;
            // Behind the bars: click any free space in the row to add a shift.
            if (week.canEdit) {
                track += '<button type="button" class="add d-add' + (items.length ? ' is-behind' : '') + '" data-action="add" data-emp="' + e.id + '" data-date="' + day + '" aria-haspopup="menu" aria-expanded="false" aria-label="Add shift or absence for ' + esc(e.name) + ' on ' + longDate(day) + '">+</button>';
            }
            items.forEach((it, lane) => {
                if (it.away) {
                    const a = it.x, g = tlBase({ start: a.start, end: a.end, breaks: [] }), end = Math.min(g.e, hi);
                    const tip = a.label + ' ' + a.start + '–' + a.end + (a.absorbed.length ? ' · instead of ' + absorbedText(a) : '');
                    const attrs = ' style="top:' + (8 + lane * LANE) + 'px;left:' + pct(g.s) + '%;width:' + (pct(end) - pct(g.s)) + '%" title="' + esc(tip) + '"';
                    track += (week.canEdit
                        ? '<button type="button" class="shift d-shift d-absence abs-block type-' + a.type.toLowerCase() + '"' + attrs + ' data-action="edit-absence" data-id="' + a.id + '" aria-haspopup="dialog" aria-label="' + esc('Edit absence for ' + e.name + ', ' + tip) + '">'
                        : '<div class="shift d-shift d-absence is-static abs-block type-' + a.type.toLowerCase() + '"' + attrs + ' aria-label="' + esc(e.name + ' is away, ' + tip) + '">')
                        + '<span class="d-text"><span class="s-time">' + a.start + '–' + a.end + (g.e > 1440 ? ' (next day)' : '') + '</span><span class="s-title">' + esc(a.label) + '</span>'
                        + (a.absorbed.length ? '<span class="s-break">Instead of ' + esc(a.absorbed.map((w) => w.title).join(', ')) + '</span>' : '') + '</span>' + (week.canEdit ? '</button>' : '</div>');
                    return;
                }
                const sh = it.x;
                h += paidHours(sh);
                const g = tlBase({ start: sh.start, end: sh.end, breaks: sh.breaks.map((b, j) => ({ id: j, start: b.start, end: b.end })) });
                const end = Math.min(g.e, hi);
                const bm = breakMins(sh);
                const label = 'Shift for ' + e.name + ', ' + sh.start + '–' + sh.end + ', ' + sh.title;
                const brks = g.breaks.filter((b) => b.e > b.s && b.s < end).map((b) => '<span class="d-brk" style="left:' + ((b.s - g.s) / (end - g.s) * 100) + '%;width:'
                    + ((Math.min(b.e, end) - b.s) / (end - g.s) * 100) + '%" title="Break ' + toT(b.s) + '–' + toT(b.e) + '"></span>').join('');
                const body = brks + '<span class="d-text"><span class="s-time">' + sh.start + '–' + sh.end + (g.e > 1440 ? ' (next day)' : '') + '</span>'
                    + '<span class="s-title">' + esc(sh.title) + '</span>' + (bm ? '<span class="s-break">' + bm + ' min break</span>' : '') + '</span>';
                const style = ' style="top:' + (8 + lane * LANE) + 'px;left:' + pct(g.s) + '%;width:' + (pct(end) - pct(g.s)) + '%" title="' + esc(sh.start + '–' + sh.end + ' ' + sh.title + (bm ? ', ' + bm + ' min break' : '')) + '"';
                track += week.canEdit
                    ? '<button type="button" class="shift d-shift t-' + esc(sh.tint) + '"' + style + ' data-action="edit" data-id="' + sh.id + '" aria-haspopup="dialog" aria-label="Edit ' + esc(label) + '">' + body + '</button>'
                    : '<div class="shift d-shift is-static t-' + esc(sh.tint) + '"' + style + ' aria-label="' + esc(label) + '">' + body + '</div>';
            });
            total += h;
            const away = abs.length ? '<div class="d-abs">' + abs.map((a) => absChip(a)).join('') + '</div>' : '';
            const height = Math.max(64, 8 + items.length * LANE);
            return '<div class="g-row d-row-grid">' + empCell(e, h, away) + '<div class="d-track' + (today ? ' today' : '') + '" style="min-height:' + height + 'px">' + track + '</div></div>';
        }).join('');

        gridEl.innerHTML = '<div class="grid-inner">' + head + rows + addEmployeeFoot() + '</div>';
        const working = week.employees.filter((e) => shiftsOn(e.id, day).length).length;
        setHeading(longDate(day), longDate(day) + ' ' + parseDate(day).getUTCFullYear() + ' · Week ' + isoWeek(day) + ' · '
            + working + ' of ' + plural(week.employees.length, 'employee', 'employees') + ' working · ' + Math.round(total) + ' h scheduled');
    }

    // ---------- month view: a calendar with each day's shifts ----------
    const MONTH_ITEMS = 4;  // shown per day before "+N more"
    function renderMonth() {
        const anchor = parseDate(ANCHOR);
        const month = anchor.getUTCMonth(), year = anchor.getUTCFullYear();
        const days = [];
        for (let d = week.from; d <= week.to; d = addDays(d, 1)) days.push(d);
        const firstEmp = week.employees[0];

        const head = '<div class="m-row m-head">' + DAY_NAMES.map((n) => '<div class="g-dayname">' + n + '</div>').join('') + '</div>';
        let cells = '';
        days.forEach((d) => {
            const dt = parseDate(d);
            const inMonth = dt.getUTCMonth() === month;
            const timed = week.absences.filter((a) => a.date === d && a.start);
            const items = week.absences.filter((a) => a.date === d && !a.start).map((a) => absChip(a, (emp(a.employeeId) || {}).name))
                .concat(week.shifts.filter((s) => s.date === d).concat(timed).sort(byStart).map((s) => {
                    const who = (emp(s.employeeId) || { name: '' }).name;
                    if (s.type) {
                        const tip = who + ' away, ' + s.label + ' ' + s.start + '–' + s.end + (s.absorbed.length ? ' · instead of ' + absorbedText(s) : '');
                        const body = '<span class="m-time">' + s.start + '</span> ' + esc(who.split(' ')[0]) + ' · ' + esc(s.label);
                        return week.canEdit
                            ? '<button type="button" class="m-shift m-abs abs-block type-' + s.type.toLowerCase() + '" data-action="edit-absence" data-id="' + s.id + '" aria-haspopup="dialog" aria-label="' + esc('Edit absence for ' + who + ', ' + tip.slice(who.length + 7)) + '" title="' + esc(tip) + '">' + body + '</button>'
                            : '<div class="m-shift m-abs abs-block type-' + s.type.toLowerCase() + '" title="' + esc(tip) + '">' + body + '</div>';
                    }
                    const label = who + ', ' + s.start + '–' + s.end + ', ' + s.title;
                    const body = '<span class="m-time">' + s.start + '</span> ' + esc(who.split(' ')[0]);
                    return week.canEdit
                        ? '<button type="button" class="m-shift t-' + esc(s.tint) + '" data-action="edit" data-id="' + s.id + '" aria-haspopup="dialog" aria-label="Edit shift for ' + esc(label) + '" title="' + esc(label) + '">' + body + '</button>'
                        : '<div class="m-shift t-' + esc(s.tint) + '" title="' + esc(label) + '">' + body + '</div>';
                }));
            const more = items.length > MONTH_ITEMS ? '<a class="m-more" href="' + dayLink(d) + '">+' + (items.length - MONTH_ITEMS) + ' more</a>' : '';
            const add = week.canEdit && firstEmp ? '<button type="button" class="m-add" data-action="add" data-emp="' + firstEmp.id + '" data-date="' + d + '" aria-haspopup="menu" aria-expanded="false" aria-label="Add shift or absence on ' + longDate(d) + '">+</button>' : '';
            cells += '<div class="m-cell' + (inMonth ? '' : ' is-out') + (d === week.today ? ' today' : '') + '">'
                + '<div class="m-top"><a class="m-num' + (d === week.today ? ' is-today' : '') + '" href="' + dayLink(d) + '" aria-label="Open ' + longDate(d) + ' in the day view">' + dt.getUTCDate() + '</a>' + add + '</div>'
                + items.slice(0, MONTH_ITEMS).join('') + more + '</div>';
        });
        gridEl.innerHTML = '<div class="grid-inner m-inner">' + head + '<div class="m-grid">' + cells + '</div></div>';

        const inMonth = week.shifts.filter((s) => parseDate(s.date).getUTCMonth() === month);
        const hours = inMonth.reduce((a, s) => a + paidHours(s), 0);
        setHeading(MONTHS[month] + ' ' + year, MONTHS[month] + ' ' + year + ' · ' + plural(inMonth.length, 'shift', 'shifts') + ' · '
            + Math.round(hours) + ' h scheduled · ' + plural(week.employees.length, 'employee', 'employees'));
    }

    // ---------- week view: employees × days ----------
    function renderWeek() {
        const days = [0, 1, 2, 3, 4, 5, 6].map((i) => addDays(week.from, i));
        let total = 0;
        const head = '<div class="g-row g-head"><div class="g-emp g-emp-head">Employee</div>' + days.map((d, i) => {
            const today = d === week.today;
            return '<div class="g-day' + (today ? ' today' : '') + '"><span class="g-dayname">' + DAY_NAMES[i] + '</span>'
                + '<span class="g-daynum' + (today ? ' is-today' : '') + '">' + parseDate(d).getUTCDate() + '</span></div>';
        }).join('') + '</div>';

        const rows = week.employees.map((e) => {
            let h = 0;
            const cells = days.map((d, i) => {
                const list = shiftsOn(e.id, d);
                let inner = wholeAbsOn(e.id, d).map((a) => '<span class="abs-chip type-' + a.type.toLowerCase() + '">' + esc(a.label) + '</span>').join('');
                // Shifts and part-day absences, earliest start first.
                const items = list.map((x) => ({ x })).concat(timedAbsOn(e.id, d).map((x) => ({ x, away: true }))).sort((p, q) => byStart(p.x, q.x));
                items.forEach((it) => {
                    if (it.away) {
                        const a = it.x;
                        const tip = a.label + ' ' + a.start + '–' + a.end + (a.absorbed.length ? ' · instead of ' + absorbedText(a) : '');
                        const body = '<span class="s-time">' + a.start + '–' + a.end + '</span><span class="s-title">' + esc(a.label) + '</span>'
                            + (a.absorbed.length ? '<span class="s-break">Instead of ' + esc(a.absorbed.map((w) => w.title).join(', ')) + '</span>' : '');
                        inner += week.canEdit
                            ? '<button type="button" class="shift abs-block type-' + a.type.toLowerCase() + '" title="' + esc(tip) + '" data-action="edit-absence" data-id="' + a.id + '" aria-haspopup="dialog" aria-label="' + esc('Edit absence for ' + e.name + ', ' + LONG_DAYS[i] + ' ' + tip) + '">' + body + '</button>'
                            : '<div class="shift is-static abs-block type-' + a.type.toLowerCase() + '" title="' + esc(tip) + '" aria-label="' + esc(e.name + ' is away, ' + LONG_DAYS[i] + ' ' + tip) + '">' + body + '</div>';
                        return;
                    }
                    const sh = it.x;
                    const bm = breakMins(sh);
                    h += hrs(sh.start, sh.end) - bm / 60;
                    const label = 'Shift for ' + e.name + ', ' + LONG_DAYS[i] + ' ' + sh.start + '–' + sh.end + ', ' + sh.title;
                    const body = '<span class="s-time">' + sh.start + '–' + sh.end + '</span><span class="s-title">' + esc(sh.title) + '</span>'
                        + (bm ? '<span class="s-break">' + bm + ' min break</span>' : '');
                    inner += week.canEdit
                        ? '<button type="button" class="shift t-' + esc(sh.tint) + '" data-action="edit" data-id="' + sh.id + '" aria-haspopup="dialog" aria-label="Edit ' + esc(label) + '">' + body + '</button>'
                        : '<div class="shift is-static t-' + esc(sh.tint) + '" aria-label="' + esc(label) + '">' + body + '</div>';
                });
                if (week.canEdit) {
                    // A big "+" in an empty cell; a slim one under the shifts otherwise.
                    inner += '<button type="button" class="add' + (items.length ? ' add-more' : '') + '" data-action="add" data-emp="' + e.id + '" data-date="' + d + '" aria-haspopup="menu" aria-expanded="false" aria-label="Add shift or absence for ' + esc(e.name) + ' on ' + DAY_NAMES[i] + ' ' + parseDate(d).getUTCDate() + '">+</button>';
                }
                return '<div class="cell' + (items.length > 1 ? ' is-stacked' : '') + (d === week.today ? ' today' : '') + '">' + inner + '</div>';
            }).join('');
            total += h;
            return '<div class="g-row">' + empCell(e, h) + cells + '</div>';
        }).join('');

        gridEl.innerHTML = '<div class="grid-inner">' + head + rows + addEmployeeFoot() + '</div>';

        const first = parseDate(days[0]), last = parseDate(days[6]);
        const span = first.getUTCMonth() === last.getUTCMonth()
            ? first.getUTCDate() + '–' + last.getUTCDate() + ' ' + MONTHS[last.getUTCMonth()] + ' ' + last.getUTCFullYear()
            : first.getUTCDate() + ' ' + MONTHS[first.getUTCMonth()] + ' – ' + last.getUTCDate() + ' ' + MONTHS[last.getUTCMonth()] + ' ' + last.getUTCFullYear();
        setHeading('Week ' + isoWeek(week.from), 'Week ' + isoWeek(week.from) + ' · ' + span + ' · '
            + plural(week.employees.length, 'employee', 'employees') + ' · ' + Math.round(total) + ' h scheduled');
    }

    gridEl.addEventListener('click', (ev) => {
        const btn = ev.target.closest('[data-action]');
        if (!btn) return;
        if (btn.dataset.action === 'add') openAddMenu(btn, ev);
        if (btn.dataset.action === 'edit') openEdit(Number(btn.dataset.id), btn);
        if (btn.dataset.action === 'edit-absence') openEditAbsence(Number(btn.dataset.id), btn);
    });

    // ---------- the "+" menu: add a shift or an absence ----------
    let addMenu = null;  // { el, btn, empId, date }
    function openAddMenu(btn, ev) {
        const again = addMenu && addMenu.btn === btn;
        closeAddMenu(false);
        if (again) return;
        const el = document.createElement('div');
        el.className = 'add-menu';
        el.setAttribute('role', 'menu');
        el.setAttribute('aria-label', 'Add');
        el.innerHTML = '<button type="button" role="menuitem" data-add="shift">' + ICON_CLOCK + 'Shift</button>'
            + '<button type="button" role="menuitem" data-add="absence">' + ICON_AWAY + 'Absence</button>';
        document.body.appendChild(el);
        // Under the "+" (or where the row was clicked, for the day view's full-width button), kept on screen.
        const r = btn.getBoundingClientRect();
        const byPointer = ev && ev.detail > 0 && r.width > 120;
        const x = byPointer ? ev.clientX : r.left + r.width / 2;
        const y = byPointer ? ev.clientY + 6 : r.bottom + 4;
        const w = el.offsetWidth, h = el.offsetHeight;
        el.style.left = Math.max(8, Math.min(x - w / 2, window.innerWidth - w - 8)) + 'px';
        el.style.top = (y + h > window.innerHeight - 8 ? Math.max(8, (byPointer ? ev.clientY : r.top) - h - 4) : y) + 'px';
        btn.setAttribute('aria-expanded', 'true');
        addMenu = { el, btn, empId: Number(btn.dataset.emp), date: btn.dataset.date };
        el.querySelector('button').focus();
    }
    function closeAddMenu(refocus) {
        if (!addMenu) return;
        const m = addMenu;
        addMenu = null;
        m.el.remove();
        m.btn.setAttribute('aria-expanded', 'false');
        if (refocus && document.contains(m.btn)) m.btn.focus();
    }
    document.addEventListener('click', (ev) => {
        if (!addMenu) return;
        const item = ev.target.closest('.add-menu [data-add]');
        if (item) {
            const m = addMenu;
            closeAddMenu(false);
            if (item.dataset.add === 'absence') openNewAbsence(m.empId, m.date, m.btn);
            else openNew(m.empId, m.date, m.btn);
            return;
        }
        if (!addMenu.el.contains(ev.target) && ev.target !== addMenu.btn) closeAddMenu(false);
    });
    document.addEventListener('keydown', (ev) => {
        if (!addMenu) return;
        const items = [...addMenu.el.querySelectorAll('button')];
        const i = items.indexOf(document.activeElement);
        if (ev.key === 'Escape') { ev.preventDefault(); closeAddMenu(true); }
        else if (ev.key === 'ArrowDown' || ev.key === 'ArrowUp') {
            ev.preventDefault();
            items[(i + (ev.key === 'ArrowDown' ? 1 : -1) + items.length) % items.length].focus();
        } else if (ev.key === 'Tab') closeAddMenu(false);
    });
    window.addEventListener('resize', () => closeAddMenu(false));
    window.addEventListener('scroll', () => closeAddMenu(false), true);

    // ---------- opening the dialog ----------
    let returnFocus = null;
    let seq = 0;
    const newId = () => 'b' + (++seq);
    const tplBreaks = (t) => (t.breaks || []).map((b) => ({ id: newId(), start: b.start, end: b.end }));
    const plainBreaks = (bs) => bs.filter((b) => b.start && b.end).map((b) => ({ start: b.start, end: b.end }));
    const sig = (start, end, bs) => start + '-' + end + '|' + plainBreaks(bs).map((b) => b.start + '-' + b.end).sort().join(',');

    function openNew(empId, date, from) {
        const t = tpl(week.recentTemplateIds[0]);
        const base = { id: null, empId, date, breaks: [], listOpen: false, created: false, error: '' };
        draft = t ? { ...base, title: t.title, start: t.start, end: t.end, tint: t.tint, tplId: t.id, breaks: tplBreaks(t) }
            : { ...base, title: '', start: '09:00', end: '17:00', tint: emp(empId).tint, tplId: null };
        returnFocus = from;
        dialog = 'shift';
        render({ focus: 'shift-dlg-title' });
    }

    function openEdit(id, from) {
        const sh = week.shifts.find((s) => s.id === id);
        if (!sh) return;
        const t = week.templates.find((x) => x.title.toLowerCase() === sh.title.toLowerCase());
        draft = {
            id: sh.id, empId: sh.employeeId, date: sh.date, title: sh.title, start: sh.start, end: sh.end, tint: sh.tint,
            tplId: t ? t.id : null, breaks: sh.breaks.map((b) => ({ id: newId(), start: b.start, end: b.end })),
            listOpen: false, created: false, error: '',
        };
        returnFocus = from;
        dialog = 'shift';
        render({ focus: 'shift-dlg-title' });
    }

    // A new part-day absence. It starts on the person's first shift that day, the usual case being "off sick from
    // this shift"; with no shift it starts as 09–17.
    function openNewAbsence(empId, date, from) {
        const first = shiftsOn(empId, date)[0];
        draft = { kind: 'absence', id: null, empId, date, type: 'SICK', start: first ? first.start : '09:00', end: first ? first.end : '17:00', breaks: [], error: '' };
        returnFocus = from;
        dialog = 'absence';
        render({ focus: 'abs-dlg-title' });
    }

    function openEditAbsence(id, from) {
        const a = week.absences.find((x) => x.id === id && x.start);
        if (!a) return;
        draft = { kind: 'absence', id: a.id, empId: a.employeeId, date: a.date, type: a.type, start: a.start, end: a.end, breaks: [], error: '' };
        returnFocus = from;
        dialog = 'absence';
        render({ focus: 'abs-dlg-title' });
    }

    // The person's shifts as they would be just before the draft absence is applied. When an absence is being edited,
    // the time it absorbed goes back first (the server does the same): each piece rejoins the touching parts of the
    // shift it came from, or comes back on its own.
    function shiftsBeforeAbsence() {
        const d = draft;
        let list = week.shifts.filter((s) => s.employeeId === d.empId);
        const orig = d.id ? week.absences.find((a) => a.id === d.id && a.start) : null;
        if (orig && orig.employeeId === d.empId) {
            const me = spanIn(orig, orig.date);
            const sp = (x) => spanIn(x, orig.date);
            orig.absorbed.forEach((w) => {
                let s = mins(w.start);
                if (s < me[0]) s += 1440;
                const e = s + hrs(w.start, w.end) * 60;
                const left = list.find((x) => x.title === w.title && sp(x)[1] === s);
                const right = list.find((x) => x.title === w.title && sp(x)[0] === e);
                const from = left ? sp(left)[0] : s, to = right ? sp(right)[1] : e;
                const t = week.templates.find((x) => x.title.toLowerCase() === w.title.toLowerCase());
                const tint = (left || right || t || { tint: 'sage' }).tint;
                list = list.filter((x) => x !== left && x !== right);
                list.push({ id: (left || right || {}).id, employeeId: d.empId, title: w.title, tint, breaks: [],
                    date: addDays(orig.date, Math.floor(from / 1440)), start: toT(from), end: toT(to) });
            });
        }
        return d.date ? list.filter((s) => near(s.date, d.date)) : [];
    }

    function close() {
        dialog = null; draft = null; drag = null;
        dlgRoot.innerHTML = '';
        document.body.classList.remove('dlg-open');
        if (returnFocus && document.contains(returnFocus)) returnFocus.focus();
    }

    // ---------- timeline maths (same as the mock) ----------
    function tlBase(d) {
        const s = mins(d.start); let e = mins(d.end); if (e <= s) e += 1440;
        const breaks = d.breaks.filter((b) => b.start && b.end).map((b) => ({
            id: b.id, s: s + ((mins(b.start) - s + 1440) % 1440), e: s + ((mins(b.end) - s + 1440) % 1440),
        }));
        return { s, e, breaks };
    }
    function tlApply(desc, g, d) {
        const cl = (v, lo, hi) => Math.min(Math.max(v, lo), hi);
        const ok = g.breaks.filter((b) => b.e > b.s && b.s >= g.s && b.e <= g.e);
        const firstB = ok.length ? Math.min(...ok.map((b) => b.s)) : g.e;
        const lastB = ok.length ? Math.max(...ok.map((b) => b.e)) : g.s;
        if (desc.kind === 'shift') {
            const dd = cl(d, -g.s, 1439 - g.s);
            return { s: g.s + dd, e: g.e + dd, breaks: g.breaks.map((b) => ({ ...b, s: b.s + dd, e: b.e + dd })) };
        }
        if (desc.kind === 'shiftStart') return { ...g, s: cl(g.s + d, Math.max(0, g.e - 1440 + 15), Math.min(g.e - 15, firstB)) };
        if (desc.kind === 'shiftEnd') return { ...g, e: cl(g.e + d, Math.max(g.s + 15, lastB), g.s + 1440) };
        return { ...g, breaks: g.breaks.map((b) => {
            if (b.id !== desc.id) return b;
            if (desc.kind === 'break') { const len = Math.max(15, b.e - b.s); const ns = cl(b.s + d, g.s, g.e - len); return { ...b, s: ns, e: ns + len }; }
            if (desc.kind === 'breakStart') return { ...b, s: cl(b.s + d, g.s, b.e - 15) };
            return { ...b, e: cl(b.e + d, b.s + 15, g.e) };
        }) };
    }
    const tlAxis = (g) => [Math.max(0, Math.floor(g.s / 60) * 60 - 60), Math.min(2880, Math.ceil(g.e / 60) * 60 + 60)];
    // The person's shifts next to the absence being drawn, so the timeline shows what it would cover.
    // Only shifts on the absence's own day, or that reach into the absence, so a shift the next evening doesn't stretch the axis.
    function ghostShifts() {
        if (!draft || draft.kind !== 'absence' || !draft.date || !draft.start || !draft.end) return [];
        const me = spanIn(draft, draft.date);
        return shiftsBeforeAbsence().map((s) => ({ s, r: spanIn(s, draft.date) }))
            .filter((x) => (x.r[1] > 0 && x.r[0] < 1440) || (x.r[0] < me[1] && me[0] < x.r[1]));
    }
    function axisOf(g) {
        const ax = tlAxis(g);
        ghostShifts().forEach((x) => {
            ax[0] = Math.min(ax[0], Math.max(0, Math.floor(x.r[0] / 60) * 60));
            ax[1] = Math.max(ax[1], Math.min(2880, Math.ceil(x.r[1] / 60) * 60));
        });
        return ax;
    }
    function tlCommit(g) {
        draft = { ...draft, start: toT(g.s), end: toT(g.e), breaks: draft.breaks.map((b) => {
            const nb = g.breaks.find((x) => x.id === b.id);
            return nb ? { ...b, start: toT(nb.s), end: toT(nb.e) } : b;
        }) };
    }

    // ---------- derived state for the dialog ----------
    function derive() {
        const d = draft, tpls = week.templates;
        const q = d.title.trim(), ql = q.toLowerCase();
        const exact = tpls.find((t) => t.title.toLowerCase() === ql);
        const found = ql ? tpls.filter((t) => t.title.toLowerCase().includes(ql)) : tpls;
        const canCreate = !!q && !exact;
        const L = d.start && d.end ? hrs(d.start, d.end) * 60 : 0;
        const rel = (t) => (mins(t) - mins(d.start) + 1440) % 1440;
        const spans = d.breaks.map((b) => (b.start && b.end && d.start) ? [rel(b.start), rel(b.end) === 0 && mins(b.end) !== mins(d.start) ? 1440 : rel(b.end)] : null);
        let breakErr = false, breakTotal = 0;
        const breakRows = d.breaks.map((b, j) => {
            const sp = spans[j];
            let err = '';
            if (!sp) err = 'Add a start and an end time.';
            else if (sp[0] >= L || sp[1] > L) err = 'The break must be within the shift (' + d.start + '–' + d.end + ').';
            else if (sp[1] <= sp[0]) err = 'The break must end after it starts.';
            else if (spans.some((o, k) => k !== j && o && o[1] > o[0] && sp[0] < o[1] && o[0] < sp[1])) err = 'Breaks can\'t overlap.';
            if (err) breakErr = true; else breakTotal += sp[1] - sp[0];
            return { b, err, len: !err && sp ? (sp[1] - sp[0]) + ' min' : '' };
        });
        // The person's other shifts from the day before to the day after, as minutes from midnight on the draft's date,
        // so an overnight shift that runs into this one counts as an overlap (the server checks the same).
        const span = (sh) => {
            const off = Math.round((parseDate(sh.date) - parseDate(d.date)) / 86400000) * 1440;
            const s = off + mins(sh.start);
            return [s, s + hrs(sh.start, sh.end) * 60];
        };
        const others = d.date ? week.shifts.filter((s) => s.employeeId === d.empId && s.id !== d.id
            && Math.abs(parseDate(s.date) - parseDate(d.date)) <= 86400000) : [];
        const me = d.date && d.start && d.end && d.start !== d.end ? span({ date: d.date, start: d.start, end: d.end }) : null;
        const overlap = me ? others.sort(byStart).find((o) => { const r = span(o); return me[0] < r[1] && r[0] < me[1]; }) : null;
        const sameDay = others.filter((o) => o.date === d.date && o !== overlap).sort(byStart);
        const away = wholeAbsOn(d.empId, d.date);
        // A part-day absence blocks shifts at the same time (the server checks the same).
        const awayNear = d.date ? week.absences.filter((a) => a.start && a.employeeId === d.empId && near(a.date, d.date)) : [];
        const awayClash = me ? awayNear.find((a) => { const r = spanIn(a, d.date); return me[0] < r[1] && r[0] < me[1]; }) : null;
        const awayLater = awayNear.filter((a) => a.date === d.date && a !== awayClash);
        const recent = week.recentTemplateIds.map(tpl).filter(Boolean).slice(0, 4);
        const updatable = !!exact && !!d.start && !!d.end && d.start !== d.end && !breakErr
            && sig(exact.start, exact.end, exact.breaks || []) !== sig(d.start, d.end, d.breaks);
        return { q, exact, found, canCreate, breakRows, breakErr, breakTotal, overlap, sameDay, away, awayClash, awayLater, recent, updatable,
            canSave: !!q && !!d.start && !!d.end && d.start !== d.end && !breakErr && !!d.date && !overlap && !awayClash };
    }

    function paidText(d, v) {
        return (d.start && d.end && d.start !== d.end)
            ? fmtH(hrs(d.start, d.end) - v.breakTotal / 60) + (v.breakTotal ? ' paid' : '') + (mins(d.end) <= mins(d.start) ? ' · ends next day' : '')
            : '—';
    }

    // While a time or date field is being typed in, only refresh what depends on it; the full render waits for blur,
    // so the browser's own segment editing isn't interrupted.
    function lightRefresh() {
        const abs = draft.kind === 'absence';
        const v = abs ? deriveAbs() : derive();
        const paid = dlgRoot.querySelector('.paid');
        if (paid) paid.textContent = abs ? lengthText(draft) : paidText(draft, v);
        const btn = dlgRoot.querySelector('#save-shift');
        if (btn) btn.disabled = !(v.canSave && !saving);
        if (draft.start && draft.end && dlgRoot.querySelector('[data-track]')) paintTimeline(tlBase(draft));
    }
    let pendingFull = false;

    // ---------- rendering the dialog ----------
    function render(opts) {
        opts = opts || {};
        pendingFull = false;
        const active = document.activeElement;
        const keepFocus = opts.focus || (active && dlgRoot.contains(active) && active.id ? active.id : null);
        const caret = active && active.id === keepFocus && typeof active.selectionStart === 'number' ? [active.selectionStart, active.selectionEnd] : null;
        const scroll = dlgRoot.querySelector('.dlg') ? dlgRoot.querySelector('.dlg').scrollTop : 0;

        if (dialog === 'shift') dlgRoot.innerHTML = shiftDialogHtml();
        else if (dialog === 'absence') dlgRoot.innerHTML = absenceDialogHtml();
        else if (dialog === 'export') dlgRoot.innerHTML = exportDialogHtml();
        else { dlgRoot.innerHTML = ''; return; }
        document.body.classList.add('dlg-open');
        const box = dlgRoot.querySelector('.dlg'); if (box) box.scrollTop = scroll;

        if (keepFocus) {
            const el = document.getElementById(keepFocus);
            if (el) {
                el.focus({ preventScroll: true });
                if (caret && typeof el.setSelectionRange === 'function') { try { el.setSelectionRange(caret[0], caret[1]); } catch (_) { /* not a text field */ } }
            }
        }
        if (dialog === 'shift' || dialog === 'absence') paintTimeline(drag ? tlApply(drag.desc, drag.base, drag.delta) : tlBase(draft));
    }

    const ICON_PLUS = '<svg width="16" height="16" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" aria-hidden="true"><path d="M12 5v14M5 12h14"></path></svg>';
    const ICON_BIN = '<svg width="18" height="18" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" aria-hidden="true"><path d="M3 6h18M8 6V4h8v2M19 6l-1 14H6L5 6"></path></svg>';
    const ICON_WARN = '<svg width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.2" stroke-linecap="round" aria-hidden="true"><path d="M10.3 3.9 1.8 18a2 2 0 0 0 1.7 3h17a2 2 0 0 0 1.7-3L13.7 3.9a2 2 0 0 0-3.4 0z"></path><path d="M12 9v4M12 17h.01"></path></svg>';
    const ICON_REFRESH = '<svg width="16" height="16" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" aria-hidden="true"><path d="M21 12a9 9 0 1 1-3-6.7L21 8"></path><path d="M21 3v5h-5"></path></svg>';
    const updateTplText = (t) => {
        const bs = plainBreaks(draft.breaks);
        return 'Update the ' + t.title + ' template to ' + draft.start + '–' + draft.end
            + (bs.length ? ' with breaks ' + bs.map((b) => b.start + '–' + b.end).join(', ') : ' with no breaks');
    };
    const ICON_CLOCK = '<svg width="16" height="16" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" aria-hidden="true"><circle cx="12" cy="12" r="9"></circle><path d="M12 7v5l3 2"></path></svg>';
    const ICON_AWAY = '<svg width="16" height="16" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" aria-hidden="true"><rect x="3" y="4" width="18" height="18" rx="2"></rect><path d="M16 2v4M8 2v4M3 10h18M9.5 14.5l5 5M14.5 14.5l-5 5"></path></svg>';
    const ICON_ALERT = '<svg width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.2" stroke-linecap="round" aria-hidden="true"><circle cx="12" cy="12" r="10"></circle><path d="M12 8v4M12 16h.01"></path></svg>';

    function shiftDialogHtml() {
        const d = draft, v = derive();
        const who = emp(d.empId);
        const quick = v.recent.length ? '<div class="d-section"><div class="d-label">Recent shifts</div><div class="chips">'
            + v.recent.map((t) => '<button type="button" class="chip' + (d.tplId === t.id ? ' is-on' : '') + '" aria-pressed="' + (d.tplId === t.id) + '" data-pick="' + t.id + '" id="chip-' + t.id + '">'
                + '<span class="dot t-' + esc(t.tint) + '"></span>' + esc(t.title) + '<span class="chip-time">' + t.start + '–' + t.end + '</span></button>').join('')
            + '</div></div>' : '';

        const timeline = (d.start && d.end) ? '<div class="d-section">'
            + '<div class="tl-head"><span class="d-label">Drag to move · drag edges to change times</span><span class="tl-live" aria-live="polite"></span>'
            + '<button type="button" class="text-btn" data-do="add-break" id="add-break">' + ICON_PLUS + 'Add break</button></div>'
            + '<div class="tl-track" data-track="1"><div class="tl-ticks"></div>'
            + '<div class="tl-box"><button type="button" class="tl-shift t-' + esc(d.tint || 'sage') + '" data-tl="shift" id="tl-shift"></button>'
            + '<button type="button" class="tl-h tl-h-l" role="slider" aria-label="Shift start" data-tl="shiftStart" id="tl-start"></button>'
            + '<button type="button" class="tl-h tl-h-r" role="slider" aria-label="Shift end" data-tl="shiftEnd" id="tl-end"></button>'
            + d.breaks.filter((b) => b.start && b.end).map((b) => {
                const row = v.breakRows.find((r) => r.b.id === b.id) || {};
                return '<div class="tl-bbox" data-bbox="' + b.id + '"><button type="button" class="tl-brk' + (row.err ? ' is-bad' : '') + '" data-tl="break" data-bid="' + b.id + '" id="tl-b-' + b.id + '"></button>'
                    + '<button type="button" class="tl-h tl-h-l" role="slider" aria-label="Break start" data-tl="breakStart" data-bid="' + b.id + '" id="tl-bs-' + b.id + '"></button>'
                    + '<button type="button" class="tl-h tl-h-r" role="slider" aria-label="Break end" data-tl="breakEnd" data-bid="' + b.id + '" id="tl-be-' + b.id + '"></button></div>';
            }).join('')
            + '</div></div>'
            + '<div class="warn warn-i" id="cover-warn" role="status" hidden>' + ICON_WARN + '<span></span></div>'
            + '</div>' : '';

        const listOpen = d.listOpen && (v.found.length > 0 || v.canCreate);
        const list = listOpen ? '<div id="tpl-list" role="listbox" aria-label="Shift templates" class="combo-list">'
            + v.found.map((t) => '<button type="button" class="opt" role="option" aria-selected="' + (d.tplId === t.id) + '" data-pick="' + t.id + '" tabindex="-1">'
                + '<span class="dot t-' + esc(t.tint) + '"></span><span class="opt-title">' + esc(t.title) + '</span><span class="opt-time">' + t.start + '–' + t.end + '</span></button>').join('')
            + (v.canCreate ? '<button type="button" class="opt opt-new" role="option" aria-selected="false" data-do="create" tabindex="-1">' + ICON_PLUS + 'Save “' + esc(v.q) + '” as a new shift</button>' : '')
            + '</div>' : '';

        const warn = (v.overlap ? '<div class="err" role="alert">' + ICON_ALERT + esc(who.name) + ' already works ' + esc(v.overlap.title) + ' ' + v.overlap.start + '–' + v.overlap.end
                + (v.overlap.date === d.date ? '' : ' on ' + longDate(v.overlap.date)) + ' at that time. Shifts for the same person can\'t overlap.</div>' : '')
            + (v.sameDay.length ? '<div class="muted small">' + esc(who.name.split(' ')[0]) + ' also works ' + v.sameDay.map((o) => esc(o.title) + ' ' + o.start + '–' + o.end).join(', ') + ' this day.</div>' : '')
            + v.away.map((a) => '<div class="warn" role="status">' + esc(who.name) + ' is away this day (' + esc(a.label.toLowerCase()) + ').</div>').join('')
            + (v.awayClash ? '<div class="err" role="alert">' + ICON_ALERT + esc(who.name) + ' is away ' + v.awayClash.start + '–' + v.awayClash.end
                + (v.awayClash.date === d.date ? '' : ' on ' + longDate(v.awayClash.date)) + ' (' + esc(v.awayClash.label.toLowerCase()) + '). Shifts can\'t overlap an absence.</div>' : '')
            + v.awayLater.map((a) => '<div class="warn" role="status">' + esc(who.name) + ' is away ' + a.start + '–' + a.end + ' this day (' + esc(a.label.toLowerCase()) + ').</div>').join('');

        const paid = paidText(d, v);

        const breaks = '<div class="d-section"><div class="d-label">Breaks</div>'
            + (d.breaks.length === 0 ? '<div class="muted small">No breaks.</div>' : '')
            + v.breakRows.map((r, j) => '<div class="break-row"><div class="d-row">'
                + '<label class="fld">Break start<input class="inp' + (r.err ? ' is-bad' : '') + '" type="time" value="' + esc(r.b.start) + '" data-bfield="start" data-bid="' + r.b.id + '" id="bs-' + r.b.id + '"' + (r.err ? ' aria-invalid="true"' : '') + '></label>'
                + '<label class="fld">Break end<input class="inp' + (r.err ? ' is-bad' : '') + '" type="time" value="' + esc(r.b.end) + '" data-bfield="end" data-bid="' + r.b.id + '" id="be-' + r.b.id + '"' + (r.err ? ' aria-invalid="true"' : '') + '></label>'
                + '<div class="break-len">' + r.len + '</div>'
                + '<button type="button" class="icon-btn" aria-label="Remove break ' + (j + 1) + '" data-do="remove-break" data-bid="' + r.b.id + '">' + ICON_BIN + '</button></div>'
                + (r.err ? '<div class="err" role="alert">' + ICON_ALERT + esc(r.err) + '</div>' : '')
                + '<div class="err cov-note" data-cov="' + r.b.id + '" hidden>' + ICON_WARN + '<span></span></div>' + '</div>').join('')
            + '</div>';

        return '<div class="overlay" data-do="backdrop"><div class="dlg" role="dialog" aria-modal="true" aria-labelledby="shift-dlg-title">'
            + '<div><h2 id="shift-dlg-title" tabindex="-1">' + (d.id ? 'Edit shift' : 'New shift') + '</h2><div class="muted">' + esc(who.name) + ' · ' + longDate(d.date) + '</div></div>'
            + quick + timeline
            + '<div class="fld"><label for="shift-name">Shift title</label><div class="combo">'
            + '<input id="shift-name" class="inp" type="text" role="combobox" aria-autocomplete="list" aria-expanded="' + listOpen + '" aria-controls="tpl-list" autocomplete="off" maxlength="80" placeholder="Search templates or name a new shift" value="' + esc(d.title) + '">'
            + list + '</div>'
            + (v.canCreate && !listOpen ? '<span class="muted small">New shift — it is saved as a template when you save.</span>' : '')
            + '</div>'
            + '<div class="d-row"><div class="fld grow"><label for="shift-emp">Assigned to</label><select id="shift-emp" class="inp">'
            + week.employees.map((e) => '<option value="' + e.id + '"' + (e.id === d.empId ? ' selected' : '') + '>' + esc(e.name) + '</option>').join('')
            + '</select></div><div class="fld"><label for="shift-date">Date</label><input id="shift-date" class="inp" type="date" value="' + d.date + '"></div></div>'
            + warn
            + '<div class="d-row end"><label class="fld">Start<input id="shift-start" class="inp" type="time" value="' + esc(d.start) + '"></label>'
            + '<label class="fld">End<input id="shift-end" class="inp" type="time" value="' + esc(d.end) + '"></label>'
            + '<div class="paid">' + paid + '</div></div>'
            + breaks
            + (d.error ? '<div class="err" role="alert">' + ICON_ALERT + esc(d.error) + '</div>' : '')
            + '<div class="d-actions">'
            + '<div class="push-left d-left">'
            + (d.id ? '<button type="button" class="text-btn danger" data-do="delete"' + (v.updatable ? ' aria-label="Delete shift" title="Delete shift">' + ICON_BIN : '>' + ICON_BIN + 'Delete shift') + '</button>' : '')
            + (v.updatable ? '<button type="button" class="text-btn" data-do="update-template" id="update-tpl" title="' + esc(updateTplText(v.exact)) + '" aria-label="' + esc(updateTplText(v.exact)) + '">' + ICON_REFRESH + 'Update “' + esc(v.exact.title) + '”</button>' : '')
            + '</div>'
            + '<button type="button" class="text-btn" data-do="close">Cancel</button>'
            + '<button type="button" class="button" data-do="save" id="save-shift"' + (v.canSave && !saving ? '' : ' disabled') + '>' + (saving ? 'Saving…' : d.id ? 'Save changes' : 'Add shift') + '</button>'
            + '</div></div></div>';
    }

    // ---------- the absence dialog ----------
    // What adding the absence would do to the person's shifts, and whether it clashes with another absence.
    function deriveAbs() {
        const d = draft;
        const valid = !!d.date && !!d.start && !!d.end && d.start !== d.end;
        const me = valid ? spanIn({ date: d.date, start: d.start, end: d.end }, d.date) : null;
        const effects = me ? shiftsBeforeAbsence()
            .sort((a, b) => (a.date < b.date ? -1 : a.date > b.date ? 1 : byStart(a, b)))
            .map((s) => {
                const r = spanIn(s, d.date);
                const a = Math.max(me[0], r[0]), b = Math.min(me[1], r[1]);
                if (a >= b) return null;
                const parts = [];
                if (r[0] < a) parts.push([r[0], a]);
                if (b < r[1]) parts.push([b, r[1]]);
                return { s, cut: [a, b], parts };
            }).filter(Boolean) : [];
        const clash = me ? week.absences.filter((a) => a.employeeId === d.empId && a.id !== d.id && near(a.date, d.date)).find((a) => {
            // A whole-day absence covers its date from midnight to midnight.
            const r = spanIn(a.start ? a : { date: a.date, start: '00:00', end: '00:00' }, d.date);
            return me[0] < r[1] && r[0] < me[1];
        }) : null;
        const orig = d.id ? week.absences.find((a) => a.id === d.id && a.start) : null;
        const changed = !orig || orig.employeeId !== d.empId || orig.date !== d.date || orig.type !== d.type || orig.start !== d.start || orig.end !== d.end;
        return { effects, clash, orig, canSave: valid && !clash && changed };
    }

    const lengthText = (d) => (d.start && d.end && d.start !== d.end)
        ? fmtH(hrs(d.start, d.end)) + (mins(d.end) <= mins(d.start) ? ' · ends next day' : '') : '—';
    const range = (p) => toT(p[0]) + '–' + toT(p[1]);

    function effectText(f) {
        const s = f.s, name = esc(s.title) + ' ' + s.start + '–' + s.end + (s.date === draft.date ? '' : ' (' + longDate(s.date) + ')');
        if (!f.parts.length) return name + ' is fully covered and becomes part of the absence.';
        if (f.parts.length === 1) return name + ' is shortened to ' + range(f.parts[0]) + '. ' + range(f.cut) + ' becomes part of the absence.';
        return name + ' is split: ' + range(f.parts[0]) + ' and ' + range(f.parts[1]) + ' stay. ' + range(f.cut) + ' becomes part of the absence.';
    }

    function absenceDialogHtml() {
        const d = draft, v = deriveAbs();
        const who = emp(d.empId);
        const timeline = (d.start && d.end) ? '<div class="d-section">'
            + '<div class="tl-head"><span class="d-label">Drag to move · drag edges to change times</span><span class="tl-live" aria-live="polite"></span></div>'
            + '<div class="tl-track is-abs" data-track="1"><div class="tl-ticks"></div><div class="tl-ghosts" aria-hidden="true"></div>'
            + '<div class="tl-box"><button type="button" class="tl-shift tl-abs type-' + d.type.toLowerCase() + '" data-tl="shift" id="tl-shift"></button>'
            + '<button type="button" class="tl-h tl-h-l" role="slider" aria-label="Absence start" data-tl="shiftStart" id="tl-start"></button>'
            + '<button type="button" class="tl-h tl-h-r" role="slider" aria-label="Absence end" data-tl="shiftEnd" id="tl-end"></button>'
            + '</div></div></div>' : '';
        const effects = v.effects.length ? '<div class="info" role="status">' + v.effects.map((f) => '<span>' + effectText(f) + '</span>').join('') + '</div>' : '';
        const clash = v.clash ? '<div class="err" role="alert">' + ICON_ALERT + esc(who.name) + ' is already away '
            + (v.clash.start ? v.clash.start + '–' + v.clash.end : 'all day') + (v.clash.date === d.date ? '' : ' on ' + longDate(v.clash.date))
            + ' (' + esc(v.clash.label.toLowerCase()) + '). Absences for the same person can\'t overlap.</div>' : '';

        return '<div class="overlay" data-do="backdrop"><div class="dlg" role="dialog" aria-modal="true" aria-labelledby="abs-dlg-title">'
            + '<div><h2 id="abs-dlg-title" tabindex="-1">' + (d.id ? 'Edit absence' : 'New absence') + '</h2><div class="muted">' + esc(who.name) + ' · ' + longDate(d.date) + '</div></div>'
            + timeline
            + '<div class="fld"><label for="abs-type">Reason</label><select id="abs-type" class="inp">'
            + REASONS.map((r) => '<option value="' + r[0] + '"' + (r[0] === d.type ? ' selected' : '') + '>' + r[1] + '</option>').join('')
            + '</select></div>'
            + '<div class="d-row"><div class="fld grow"><label for="shift-emp">Assigned to</label><select id="shift-emp" class="inp">'
            + week.employees.map((e) => '<option value="' + e.id + '"' + (e.id === d.empId ? ' selected' : '') + '>' + esc(e.name) + '</option>').join('')
            + '</select></div><div class="fld"><label for="shift-date">Date</label><input id="shift-date" class="inp" type="date" value="' + d.date + '"></div></div>'
            + '<div class="d-row end"><label class="fld">Start<input id="shift-start" class="inp" type="time" value="' + esc(d.start) + '"></label>'
            + '<label class="fld">End<input id="shift-end" class="inp" type="time" value="' + esc(d.end) + '"></label>'
            + '<div class="paid">' + lengthText(d) + '</div></div>'
            + clash + effects
            + (d.error ? '<div class="err" role="alert">' + ICON_ALERT + esc(d.error) + '</div>' : '')
            + (v.orig && v.orig.absorbed.length ? '<div class="muted small">Deleting it gives ' + esc(absorbedText(v.orig)) + ' back to the schedule.</div>' : '')
            + '<div class="d-actions">'
            + '<div class="push-left d-left">' + (d.id ? '<button type="button" class="text-btn danger" data-do="delete">' + ICON_BIN + 'Delete absence</button>' : '') + '</div>'
            + '<button type="button" class="text-btn" data-do="close">Cancel</button>'
            + '<button type="button" class="button" data-do="save" id="save-shift"' + (v.canSave && !saving ? '' : ' disabled') + '>' + (saving ? 'Saving…' : d.id ? 'Save changes' : 'Add absence') + '</button>'
            + '</div></div></div>';
    }

    // Parts of each break when nobody else scheduled that day is working (their own breaks count as not working).
    // Only checked when someone else is scheduled that day; shifts running over from the day before don't count.
    function coverage(g) {
        const others = week.shifts.filter((s) => s.date === draft.date && s.employeeId !== draft.empId && s.id !== draft.id)
            .map((s) => tlBase({ start: s.start, end: s.end, breaks: s.breaks.map((b, j) => ({ id: j, start: b.start, end: b.end })) }));
        const gaps = {};
        if (!others.length) return gaps;
        const working = (m) => others.some((o) => m >= o.s && m < o.e && !o.breaks.some((b) => m >= b.s && m < b.e));
        g.breaks.forEach((b) => {
            if (!(b.e > b.s && b.s >= g.s && b.e <= g.e)) return;
            const out = []; let from = null;
            for (let m = b.s; m <= b.e; m++) {
                const gap = m < b.e && !working(m);
                if (gap && from === null) from = m;
                if (!gap && from !== null) { out.push(toT(from) + '–' + toT(m)); from = null; }
            }
            if (out.length) gaps[b.id] = out;
        });
        return gaps;
    }

    function paintCoverage(g) {
        const bad = new Set(derive().breakRows.filter((r) => r.err).map((r) => r.b.id));
        const gaps = coverage(g);
        Object.keys(gaps).forEach((id) => { if (bad.has(id)) delete gaps[id]; });
        dlgRoot.querySelectorAll('.tl-brk').forEach((el) => el.classList.toggle('is-warn', !!gaps[el.dataset.bid]));
        dlgRoot.querySelectorAll('[data-cov]').forEach((el) => {
            const u = gaps[el.dataset.cov];
            el.hidden = !u;
            el.lastChild.textContent = u ? 'Nobody else is working ' + u.join(', ') + '.' : '';
        });
        const box = dlgRoot.querySelector('#cover-warn');
        if (box) {
            const all = [].concat(...Object.values(gaps));
            box.hidden = !all.length;
            box.lastChild.textContent = all.length ? 'Nobody else is working ' + all.join(', ') + ' on ' + LONG_DAYS[(parseDate(draft.date).getUTCDay() + 6) % 7]
                + ' — everyone scheduled is on break or off then. Move the break so someone covers.' : '';
        }
    }

    // Moves the timeline's pieces without rebuilding them, so a drag keeps its pointer.
    function paintTimeline(g) {
        const track = dlgRoot.querySelector('[data-track]');
        if (!track) return;
        const ax = axisOf(g), span = ax[1] - ax[0];
        const pct = (v) => (Math.min(Math.max(v - ax[0], 0), span) / span * 100) + '%';
        let ticks = '';
        for (let h = ax[0]; h <= ax[1]; h += 60) ticks += '<div class="tl-tick" style="left:' + ((h - ax[0]) / span * 100) + '%"><span>' + String((h / 60) % 24).padStart(2, '0') + '</span></div>';
        track.querySelector('.tl-ticks').innerHTML = ticks;
        const box = track.querySelector('.tl-box');
        box.style.left = pct(g.s);
        box.style.width = ((Math.min(g.e, ax[1]) - Math.max(g.s, ax[0])) / span * 100) + '%';
        const sh = box.querySelector('.tl-shift');
        const isAbs = draft.kind === 'absence';
        const name = isAbs ? REASONS.find((r) => r[0] === draft.type)[1] : (draft.title || 'Shift');
        sh.textContent = name + '  ' + toT(g.s) + '–' + toT(g.e);
        sh.setAttribute('aria-label', 'Move ' + (isAbs ? 'absence ' : 'shift ') + toT(g.s) + '–' + toT(g.e) + '. Arrow keys move it 15 minutes.');
        const ghosts = track.querySelector('.tl-ghosts');
        if (ghosts) {
            // Each shift the person has, with the part the absence would take over marked.
            ghosts.innerHTML = ghostShifts().map((x) => {
                const l = Math.max(x.r[0], ax[0]), rr = Math.min(x.r[1], ax[1]);
                if (rr <= l) return '';
                const a = Math.max(g.s, l), b = Math.min(g.e, rr);
                const cut = b > a ? '<span class="tl-absorbed" style="left:' + ((a - l) / (rr - l) * 100) + '%;width:' + ((b - a) / (rr - l) * 100) + '%"></span>' : '';
                return '<div class="tl-ghost t-' + esc(x.s.tint) + '" style="left:' + ((l - ax[0]) / span * 100) + '%;width:' + ((rr - l) / span * 100) + '%" title="' + esc(x.s.title + ' ' + x.s.start + '–' + x.s.end) + '">'
                    + cut + '<span class="tl-ghost-text">' + esc(x.s.title) + ' ' + x.s.start + '–' + x.s.end + '</span></div>';
            }).join('');
        }
        box.querySelector('#tl-start').setAttribute('aria-valuetext', toT(g.s));
        box.querySelector('#tl-end').setAttribute('aria-valuetext', toT(g.e));
        const sw = g.e - g.s;
        g.breaks.forEach((b) => {
            const bb = box.querySelector('[data-bbox="' + b.id + '"]');
            if (!bb) return;
            bb.style.left = ((b.s - g.s) / sw * 100) + '%';
            bb.style.width = (Math.max(0, b.e - b.s) / sw * 100) + '%';
            bb.querySelector('.tl-brk').setAttribute('aria-label', 'Move break ' + toT(b.s) + '–' + toT(b.e) + '. Arrow keys move it 15 minutes.');
            bb.querySelector('[data-tl="breakStart"]').setAttribute('aria-valuetext', toT(b.s));
            bb.querySelector('[data-tl="breakEnd"]').setAttribute('aria-valuetext', toT(b.e));
        });
        if (!isAbs) paintCoverage(g);
        const live = dlgRoot.querySelector('.tl-live');
        if (live) live.textContent = drag ? toT(g.s) + '–' + toT(g.e) + g.breaks.filter((b) => b.e > b.s).map((b) => ' · break ' + toT(b.s) + '–' + toT(b.e)).join('') : '';
    }

    function exportDialogHtml() {
        // Defaults to the period on screen; in the month view, the month itself rather than the padding days.
        let from = week.from, to = week.to;
        if (VIEW === 'month') {
            const a = parseDate(ANCHOR);
            from = isoDate(new Date(Date.UTC(a.getUTCFullYear(), a.getUTCMonth(), 1)));
            to = isoDate(new Date(Date.UTC(a.getUTCFullYear(), a.getUTCMonth() + 1, 0)));
        }
        return '<div class="overlay" data-do="backdrop"><div class="dlg dlg-small" role="dialog" aria-modal="true" aria-labelledby="export-title">'
            + '<h2 id="export-title">Export schedule</h2>'
            + '<p class="muted">Pick the period. You get a CSV file with one row per shift: date, employee, shift, start and end, when each break starts and ends, and paid hours.</p>'
            + '<div class="d-row"><label class="fld grow">From<input class="inp" type="date" id="export-from" value="' + from + '"></label>'
            + '<label class="fld grow">To<input class="inp" type="date" id="export-to" value="' + to + '"></label></div>'
            + '<div class="d-actions"><button type="button" class="text-btn" data-do="close">Cancel</button>'
            + '<button type="button" class="button" data-do="export" id="do-export">Download CSV</button></div>'
            + '</div></div>';
    }

    // ---------- dialog events ----------
    const selectTemplate = (t) => { draft = { ...draft, title: t.title, start: t.start, end: t.end, tint: t.tint, tplId: t.id, breaks: tplBreaks(t), listOpen: false }; };
    function createFromQuery() {
        const q = draft.title.trim();
        if (!q) return;
        draft = { ...draft, title: q, tplId: null, listOpen: false, created: true,
            tint: ['sage', 'sand', 'sky', 'lilac', 'blush'][week.templates.length % 5] };
    }

    dlgRoot.addEventListener('click', async (ev) => {
        if (ev.target.matches('[data-do="backdrop"]')) { close(); return; }
        const pick = ev.target.closest('[data-pick]');
        if (pick) { selectTemplate(tpl(Number(pick.dataset.pick))); render({ focus: pick.id || 'shift-name' }); return; }
        const btn = ev.target.closest('[data-do]');
        if (!btn) return;
        const what = btn.dataset.do;
        if (what === 'close') close();
        if (what === 'create') { createFromQuery(); render({ focus: 'shift-name' }); }
        if (what === 'add-break') {
            const L = hrs(draft.start, draft.end) * 60;
            const last = draft.breaks[draft.breaks.length - 1];
            let mid = Math.max(0, Math.round((L / 2 - 15) / 30) * 30);
            if (last && last.end) mid = Math.min(Math.max(0, L - 30), ((mins(last.end) - mins(draft.start) + 1440) % 1440) + 60);
            draft = { ...draft, breaks: [...draft.breaks, { id: newId(), start: toT(mins(draft.start) + mid), end: toT(mins(draft.start) + mid + 30) }] };
            render({ focus: 'add-break' });
        }
        if (what === 'remove-break') { draft = { ...draft, breaks: draft.breaks.filter((b) => b.id !== btn.dataset.bid) }; render(); }
        if (what === 'save') await (dialog === 'absence' ? saveAbsence() : save());
        if (what === 'delete') await (dialog === 'absence' ? removeAbsence() : remove());
        if (what === 'update-template') await updateTemplate();
        if (what === 'export') doExport();
    });

    dlgRoot.addEventListener('input', (ev) => {
        const t = ev.target;
        if (!draft) return;
        if (t.id === 'shift-name') {
            const hit = week.templates.find((x) => x.title.toLowerCase() === t.value.trim().toLowerCase());
            draft = { ...draft, title: t.value, tplId: hit ? hit.id : null, tint: hit ? hit.tint : draft.tint, listOpen: true, created: false };
            render();
        } else if (t.id === 'shift-start' || t.id === 'shift-end') {
            if (!t.value) return;
            draft = { ...draft, [t.id === 'shift-start' ? 'start' : 'end']: t.value };
            pendingFull = true; lightRefresh();
        } else if (t.dataset.bfield) {
            draft = { ...draft, breaks: draft.breaks.map((b) => b.id === t.dataset.bid ? { ...b, [t.dataset.bfield]: t.value } : b) };
            pendingFull = true; lightRefresh();
        } else if (t.id === 'shift-date') {
            if (t.value) { draft = { ...draft, date: t.value }; pendingFull = true; lightRefresh(); }
        }
    });

    dlgRoot.addEventListener('change', (ev) => {
        if (ev.target.id === 'shift-emp' && draft) { draft = { ...draft, empId: Number(ev.target.value) }; render(); }
        if (ev.target.id === 'abs-type' && draft) { draft = { ...draft, type: ev.target.value }; render(); }
    });

    dlgRoot.addEventListener('focusin', (ev) => {
        if (ev.target.id === 'shift-name' && draft && !draft.listOpen) { draft = { ...draft, listOpen: true }; render(); }
    });

    dlgRoot.addEventListener('keydown', (ev) => {
        if (ev.key === 'Escape') {
            if (draft && draft.listOpen) { ev.preventDefault(); draft = { ...draft, listOpen: false }; render(); return; }
            ev.preventDefault(); close(); return;
        }
        if (ev.key === 'Tab') trapFocus(ev);
        if (ev.target.id === 'shift-name' && ev.key === 'Enter') {
            ev.preventDefault();
            const v = derive();
            if (v.exact) selectTemplate(v.exact);
            else if (v.found.length === 1) selectTemplate(v.found[0]);
            else if (v.canCreate) createFromQuery();
            render();
            return;
        }
        if (ev.target.id === 'shift-name' && ev.key === 'ArrowDown') {
            const first = dlgRoot.querySelector('#tpl-list .opt');
            if (first) { ev.preventDefault(); first.focus(); }
            return;
        }
        if (ev.target.classList.contains('opt') && (ev.key === 'ArrowDown' || ev.key === 'ArrowUp')) {
            ev.preventDefault();
            const opts = [...dlgRoot.querySelectorAll('#tpl-list .opt')];
            const i = opts.indexOf(ev.target) + (ev.key === 'ArrowDown' ? 1 : -1);
            if (i < 0) dlgRoot.querySelector('#shift-name').focus(); else if (opts[i]) opts[i].focus();
            return;
        }
        const tl = ev.target.closest('[data-tl]');
        if (tl) {
            const step = ev.shiftKey ? 60 : 15;
            const d = ev.key === 'ArrowLeft' || ev.key === 'ArrowDown' ? -step : ev.key === 'ArrowRight' || ev.key === 'ArrowUp' ? step : 0;
            if (!d) return;
            ev.preventDefault();
            tlCommit(tlApply({ kind: tl.dataset.tl, id: tl.dataset.bid }, tlBase(draft), d));
            render({ focus: tl.id });
        }
    });

    // Closes the template list when focus leaves the title field and its list.
    dlgRoot.addEventListener('focusout', () => {
        setTimeout(() => {
            if (!draft) return;
            if (pendingFull) {
                render();
                return;
            }
            if (!draft.listOpen) return;
            const a = document.activeElement;
            if (a && (a.id === 'shift-name' || a.closest('#tpl-list'))) return;
            draft = { ...draft, listOpen: false };
            render();
        }, 0);
    });

    function trapFocus(ev) {
        const els = [...dlgRoot.querySelectorAll('button:not([disabled]), input, select')].filter((e) => e.offsetParent !== null);
        if (!els.length) return;
        const first = els[0], last = els[els.length - 1];
        if (ev.shiftKey && document.activeElement === first) { ev.preventDefault(); last.focus(); }
        else if (!ev.shiftKey && document.activeElement === last) { ev.preventDefault(); first.focus(); }
    }

    // Keep focus in the title field while a template in its list is clicked (Safari doesn't focus buttons on click).
    dlgRoot.addEventListener('mousedown', (ev) => { if (ev.target.closest('#tpl-list')) ev.preventDefault(); });

    // ---------- timeline dragging ----------
    dlgRoot.addEventListener('pointerdown', (ev) => {
        const el = ev.target.closest('[data-tl]');
        if (!el || (ev.button !== undefined && ev.button !== 0)) return;
        ev.preventDefault();
        el.focus({ preventScroll: true });
        try { el.setPointerCapture(ev.pointerId); } catch (_) { /* older browsers */ }
        const track = el.closest('[data-track]');
        const base = tlBase(draft);
        const ax = axisOf(base);
        drag = { desc: { kind: el.dataset.tl, id: el.dataset.bid }, x0: ev.clientX, ppm: track.getBoundingClientRect().width / (ax[1] - ax[0]), base, delta: 0, el };
        track.classList.add('is-dragging');
    });
    dlgRoot.addEventListener('pointermove', (ev) => {
        if (!drag) return;
        const delta = Math.round((ev.clientX - drag.x0) / drag.ppm / 15) * 15;
        if (delta === drag.delta) return;
        drag.delta = delta;
        paintTimeline(tlApply(drag.desc, drag.base, delta));
    });
    function endDrag(ev, commit) {
        if (!drag) return;
        try { drag.el.releasePointerCapture(ev.pointerId); } catch (_) { /* already released */ }
        const g = tlApply(drag.desc, drag.base, drag.delta);
        const focusId = drag.el.id;
        drag = null;
        if (commit) tlCommit(g);
        render({ focus: focusId });
    }
    dlgRoot.addEventListener('pointerup', (ev) => endDrag(ev, true));
    dlgRoot.addEventListener('pointercancel', (ev) => endDrag(ev, false));

    // ---------- saving ----------
    async function save() {
        const v = derive();
        if (!v.canSave || saving) return;
        saving = true; draft = { ...draft, error: '' }; render();
        try {
            const res = await api('POST', '/shifts', {
                id: draft.id, employeeId: draft.empId, date: draft.date, start: draft.start, end: draft.end,
                title: v.q, breaks: draft.breaks.map((b) => ({ start: b.start, end: b.end })),
            });
            const wasEdit = !!draft.id;
            const date = draft.date;
            saving = false;
            close();
            await load();
            const outside = !inView(date);
            toast((wasEdit ? 'Shift updated' : 'Shift added') + (res.templateCreated ? ' · “' + res.template.title + '” saved as a template' : '')
                + (outside ? ' · it is on ' + longDate(date) + ', outside this view' : ''));
        } catch (e) {
            saving = false;
            draft = { ...draft, error: e.message };
            render();
        }
    }

    async function saveAbsence() {
        const v = deriveAbs();
        if (!v.canSave || saving) return;
        saving = true; draft = { ...draft, error: '' }; render();
        try {
            const body = { employeeId: draft.empId, date: draft.date, type: draft.type, start: draft.start, end: draft.end };
            const res = draft.id ? await api('PUT', '/absences/' + draft.id, body) : await api('POST', '/absences', body);
            const wasEdit = !!draft.id;
            const date = draft.date;
            saving = false;
            close();
            await load();
            const what = [];
            if (res.shiftsRemoved) what.push(plural(res.shiftsRemoved, 'shift', 'shifts') + ' absorbed');
            if (res.shiftsShortened) what.push(plural(res.shiftsShortened, 'shift', 'shifts') + ' shortened');
            if (res.shiftsSplit) what.push(plural(res.shiftsSplit, 'shift', 'shifts') + ' split');
            toast((wasEdit ? 'Absence updated' : 'Absence added') + (what.length ? ' · ' + what.join(', ') : '') + (inView(date) ? '' : ' · it is on ' + longDate(date) + ', outside this view'));
        } catch (e) {
            saving = false;
            draft = { ...draft, error: e.message };
            render();
        }
    }

    async function removeAbsence() {
        if (!draft || !draft.id || saving) return;
        saving = true; render();
        try {
            const res = await api('DELETE', '/absences/' + draft.id);
            saving = false;
            close();
            await load();
            toast('Absence deleted' + (res.shiftsRestored ? ' · shift time given back' : ''));
        } catch (e) {
            saving = false;
            draft = { ...draft, error: e.message };
            render();
        }
    }

    async function updateTemplate() {
        const v = derive();
        if (!v.updatable || saving) return;
        saving = true; render();
        try {
            const t = await api('PUT', '/templates/' + v.exact.id, { start: draft.start, end: draft.end, breaks: plainBreaks(draft.breaks) });
            week.templates = week.templates.map((x) => x.id === t.id ? t : x);
            saving = false;
            draft = { ...draft, tplId: t.id, error: '' };
            render({ focus: 'save-shift' });
            toast('“' + t.title + '” template updated — ' + t.start + '–' + t.end
                + (t.breaks.length ? ', ' + t.breaks.length + (t.breaks.length === 1 ? ' break' : ' breaks') : ', no breaks'));
        } catch (e) {
            saving = false;
            draft = { ...draft, error: e.message };
            render();
        }
    }

    async function remove() {
        if (!draft || !draft.id || saving) return;
        saving = true; render();
        try {
            await api('DELETE', '/shifts/' + draft.id);
            saving = false;
            close();
            await load();
            toast('Shift deleted');
        } catch (e) {
            saving = false;
            draft = { ...draft, error: e.message };
            render();
        }
    }

    // ---------- export ----------
    const exportBtn = document.getElementById('open-export');
    if (exportBtn) exportBtn.addEventListener('click', () => { returnFocus = exportBtn; dialog = 'export'; render({ focus: 'export-from' }); });

    function doExport() {
        const from = document.getElementById('export-from').value;
        const to = document.getElementById('export-to').value;
        if (!from || !to || to < from) { toast('Pick a period where the last day is on or after the first'); return; }
        window.location.href = root.dataset.exportUrl + '?from=' + from + '&to=' + to;
        close();
        toast('Downloading schedule_' + from + '_' + to + '.csv');
    }

    load().catch((e) => { gridEl.innerHTML = '<p class="err">' + ICON_ALERT + esc(e.message) + '</p>'; });
})();
