/* AEM Toolkit - shared helpers. Everything user-controlled is inserted via textContent, never innerHTML. */
(function (w, d) {
    'use strict';

    var T = w.AemToolkit = {};

    T.ext = function (path) {
        return (w.Granite && w.Granite.HTTP && w.Granite.HTTP.externalize) ? w.Granite.HTTP.externalize(path) : path;
    };

    T.endpoint = function (path) {
        var overlayRoot = '/mnt/overlay/';
        return path.indexOf(overlayRoot) === 0 ? '/apps/' + path.slice(overlayRoot.length) : path;
    };

    /** el('div', {class:'x', text:'hi', onclick: fn}, [child, 'text']) */
    T.el = function (tag, attrs, kids) {
        var n = d.createElement(tag);
        Object.keys(attrs || {}).forEach(function (k) {
            var v = attrs[k];
            if (v === null || v === undefined || v === false) { return; }
            if (k === 'class') { n.className = v; }
            else if (k === 'text') { n.textContent = v; }
            else if (k.indexOf('on') === 0) { n.addEventListener(k.slice(2), v); }
            else { n.setAttribute(k, v === true ? '' : v); }
        });
        (kids || []).forEach(function (c) {
            if (c === null || c === undefined) { return; }
            n.appendChild(typeof c === 'string' ? d.createTextNode(c) : c);
        });
        return n;
    };

    T.clear = function (n) { while (n.firstChild) { n.removeChild(n.firstChild); } return n; };
    T.q = function (root, role) { return root.querySelector('[data-role="' + role + '"]'); };

    // ---- HTTP (CSRF-aware) ----
    var csrfToken = null;
    T.csrf = function () {
        if (csrfToken !== null) { return Promise.resolve(csrfToken); }
        return fetch(T.ext('/libs/granite/csrf/token.json'), { credentials: 'same-origin' })
            .then(function (r) { return r.json(); })
            .then(function (j) { csrfToken = j.token || ''; return csrfToken; })
            .catch(function () { return ''; });
    };

    /**
     * T.call(endpoint, 'scan', {query:{...}})                -> GET  endpoint.scan.json?...
     * T.call(endpoint, 'archive', {json:{...}})              -> POST endpoint.archive.json
     * T.call(endpoint, 'export', {json:{...}, ext:'csv', raw:true}) -> resolves with the Response
     */
    T.call = function (endpoint, selector, opts) {
        opts = opts || {};
        var url = endpoint + '.' + selector + '.' + (opts.ext || 'json');
        if (opts.query) {
            var qs = Object.keys(opts.query).filter(function (k) { return opts.query[k] !== null && opts.query[k] !== undefined; })
                .map(function (k) { return encodeURIComponent(k) + '=' + encodeURIComponent(opts.query[k]); }).join('&');
            if (qs) { url += '?' + qs; }
        }
        var post = opts.json !== undefined || opts.method === 'POST';
        return (post ? T.csrf() : Promise.resolve('')).then(function (token) {
            var init = { method: post ? 'POST' : 'GET', credentials: 'same-origin', headers: {} };
            if (post && token) { init.headers['CSRF-Token'] = token; }
            if (opts.json !== undefined) {
                init.headers['Content-Type'] = 'application/json';
                init.body = JSON.stringify(opts.json);
            }
            return fetch(url, init);
        }).then(function (r) {
            if (opts.raw && r.ok) { return r; }
            var isJson = (r.headers.get('Content-Type') || '').indexOf('json') >= 0;
            return r.json().catch(function () { return {}; }).then(function (j) {
                if (!r.ok) {
                    var err = new Error(j.error || T.noServiceMessage(r.status, isJson));
                    err.status = r.status;
                    throw err;
                }
                return j;
            });
        });
    };

    /** A JSON error body means our servlet answered. Anything else means Sling handled it, i.e. no servlet is bound. */
    T.noServiceMessage = function (status, isJson) {
        return 'Request failed (HTTP ' + status + ').' + (isJson ? '' :
            ' The AEM Toolkit service did not answer - the "AEM Toolkit - Core" bundle is probably not installed or not active. ' +
            'Check /system/console/bundles and /system/console/components.');
    };

    // ---- feedback ----
    T.notify = function (message, type) {
        try {
            w.jQuery(w).adaptTo('foundation-ui').notify(undefined, message, type || 'info');
        } catch (e) { w.alert(message); }
    };
    T.showError = function (node, message) {
        if (!node) { T.notify(message, 'error'); return; }
        node.textContent = message;
        node.hidden = false;
    };

    // ---- formatting ----
    T.bytes = function (n) {
        if (n === null || n === undefined || isNaN(n)) { return ''; }
        if (n < 1024) { return n + ' B'; }
        if (n < 1048576) { return (n / 1024).toFixed(1) + ' KB'; }
        if (n < 1073741824) { return (n / 1048576).toFixed(1) + ' MB'; }
        return (n / 1073741824).toFixed(2) + ' GB';
    };
    T.date = function (iso) {
        if (!iso) { return ''; }
        var t = new Date(iso);
        return isNaN(t.getTime()) ? String(iso) : t.toLocaleString();
    };

    /** CSV cell with quoting and spreadsheet-formula neutralisation (mirrors the server-side CsvWriter). */
    T.csvCell = function (value) {
        var v = (value === null || value === undefined) ? '' : String(value);
        if (v && /^[=+\-@\t\r]/.test(v) && !/^-?\d+(\.\d+)?$/.test(v)) { v = "'" + v; }
        return /[",\r\n]/.test(v) || /^ | $/.test(v) ? '"' + v.replace(/"/g, '""') + '"' : v;
    };
    T.download = function (blob, filename) {
        var url = URL.createObjectURL(blob);
        var a = T.el('a', { href: url, download: filename });
        d.body.appendChild(a);
        a.click();
        d.body.removeChild(a);
        setTimeout(function () { URL.revokeObjectURL(url); }, 2000);
    };

    // ---- tabs: buttons [data-tab="x"] reveal panels [data-panel="x"] ----
    T.tabs = function (root, onShow) {
        var tabs = root.querySelectorAll('[data-tab]');
        function show(name) {
            Array.prototype.forEach.call(tabs, function (t) { t.setAttribute('aria-selected', String(t.getAttribute('data-tab') === name)); });
            Array.prototype.forEach.call(root.querySelectorAll('[data-panel]'), function (p) { p.hidden = p.getAttribute('data-panel') !== name; });
            if (onShow) { onShow(name); }
        }
        Array.prototype.forEach.call(tabs, function (t) { t.addEventListener('click', function () { show(t.getAttribute('data-tab')); }); });
        if (tabs.length) { show(tabs[0].getAttribute('data-tab')); }
    };

    // ---- the path picker rendered by the Granite pathfield child resource ----
    T.pathValue = function (root, fallback) {
        var f = root.querySelector('foundation-autocomplete, coral-autocomplete');
        var v = f && typeof f.value === 'string' ? f.value : '';
        if (!v) {
            var inp = root.querySelector('.tk-pathfield input[type="text"], .tk-pathfield input:not([type])');
            v = inp ? inp.value : '';
        }
        return (v || fallback || '/content/dam').trim();
    };

    // ---- schedule form fields (daily / weekly / monthly + time, UTC) ----
    function select(options) {
        return T.el('select', { class: 'tk-select' }, options.map(function (o) { return T.el('option', { value: o[0], text: o[1] }); }));
    }
    T.scheduleFields = function () {
        var freq = select([['daily', 'Daily'], ['weekly', 'Weekly'], ['monthly', 'Monthly']]);
        var time = T.el('input', { class: 'tk-input', type: 'time', value: '02:00' });
        var dow = select([['MON', 'Monday'], ['TUE', 'Tuesday'], ['WED', 'Wednesday'], ['THU', 'Thursday'],
            ['FRI', 'Friday'], ['SAT', 'Saturday'], ['SUN', 'Sunday']]);
        var dom = T.el('input', { class: 'tk-input', type: 'number', min: '1', max: '28', value: '1', style: 'width:5rem' });
        var dowWrap = T.el('label', { class: 'tk-field' }, [T.el('span', { text: 'Day of week' }), dow]);
        var domWrap = T.el('label', { class: 'tk-field' }, [T.el('span', { text: 'Day of month (1-28)' }), dom]);
        function sync() { dowWrap.hidden = freq.value !== 'weekly'; domWrap.hidden = freq.value !== 'monthly'; }
        freq.addEventListener('change', sync);
        sync();
        var node = T.el('div', { class: 'tk-row' }, [
            T.el('label', { class: 'tk-field' }, [T.el('span', { text: 'Repeat' }), freq]),
            T.el('label', { class: 'tk-field' }, [T.el('span', { text: 'Time (UTC)' }), time]),
            dowWrap, domWrap
        ]);
        return {
            node: node,
            read: function () {
                return { frequency: freq.value, time: time.value, dayOfWeek: dow.value, dayOfMonth: parseInt(dom.value, 10) || 1 };
            }
        };
    };

    /**
     * The "Schedules" tab body: list + run now + output files + delete. Administrators only (server enforced).
     * @param extraHeader optional node shown above the list (e.g. the create form)
     */
    T.schedulesPanel = function (endpoint) {
        var box = T.el('div');
        var status = T.el('div', { class: 'tk-notice tk-notice--error', hidden: true });
        var list = T.el('div');
        box.appendChild(status);
        box.appendChild(list);

        function row(s) {
            var files = T.el('div', { hidden: true, class: 'tk-muted' });
            var last = s.lastRun ? T.date(s.lastRun) : 'never';
            var tr = T.el('tr', {}, [
                T.el('td', { text: s.title }),
                T.el('td', { text: s.label }),
                T.el('td', { text: last }),
                T.el('td', {}, s.lastStatus ? [T.el('span', {
                    class: 'tk-badge ' + (s.lastStatus === 'OK' || s.lastStatus === 'SUBMITTED' ? 'tk-badge--ok' : 'tk-badge--bad'),
                    text: s.lastStatus
                })] : []),
                T.el('td', { text: s.lastMessage || '' }),
                T.el('td', { text: s.createdBy || '' }),
                T.el('td', {}, [
                    T.el('button', { class: 'tk-btn tk-btn--small', type: 'button', text: 'Run now', onclick: function () {
                        T.call(endpoint, 'runnow', { json: { id: s.id } })
                            .then(function () { T.notify('Queued. Refresh in a minute to see the result.', 'success'); })
                            .catch(function (e) { T.notify(e.message, 'error'); });
                    } }),
                    ' ',
                    T.el('button', { class: 'tk-btn tk-btn--small', type: 'button', text: 'Files', onclick: function () {
                        if (!files.hidden) { files.hidden = true; return; }
                        T.call(endpoint, 'outputs', { query: { id: s.id } }).then(function (res) {
                            T.clear(files);
                            if (!res.outputs.length) { files.textContent = 'No output files yet.'; }
                            res.outputs.forEach(function (o) {
                                var href = o.url || endpoint + '.download.csv?id=' + encodeURIComponent(s.id) + '&file=' + encodeURIComponent(o.name);
                                var linkAttrs = { href: href, text: o.name };
                                if (o.url) {
                                    linkAttrs.target = '_blank';
                                    linkAttrs.rel = 'noopener noreferrer';
                                }
                                files.appendChild(T.el('div', {}, [T.el('a', linkAttrs), ' ' + T.date(o.modified)]));
                            });
                            files.hidden = false;
                        }).catch(function (e) { T.notify(e.message, 'error'); });
                    } }),
                    ' ',
                    T.el('button', { class: 'tk-btn tk-btn--small tk-btn--danger', type: 'button', text: 'Delete', onclick: function () {
                        if (!w.confirm('Delete schedule "' + s.title + '" and its output files?')) { return; }
                        T.call(endpoint, 'unschedule', { json: { id: s.id } })
                            .then(reload)
                            .catch(function (e) { T.notify(e.message, 'error'); });
                    } }),
                    files
                ])
            ]);
            return tr;
        }

        function reload() {
            status.hidden = true;
            T.call(endpoint, 'schedules').then(function (res) {
                T.clear(list);
                if (!res.schedules.length) {
                    list.appendChild(T.el('p', { class: 'tk-muted', text: 'No schedules yet.' }));
                    return;
                }
                var head = T.el('tr', {}, ['Title', 'Repeats', 'Last run', 'Status', 'Result', 'Created by', ''].map(function (h) { return T.el('th', { text: h }); }));
                var body = T.el('tbody', {}, res.schedules.map(row));
                list.appendChild(T.el('div', { class: 'tk-tablewrap' }, [T.el('table', { class: 'tk-table' }, [T.el('thead', {}, [head]), body])]));
            }).catch(function (e) {
                T.clear(list);
                T.showError(status, e.status === 403 ? 'Only administrators can view and manage schedules.' : e.message);
            });
        }
        return { node: box, reload: reload };
    };
}(window, document));
