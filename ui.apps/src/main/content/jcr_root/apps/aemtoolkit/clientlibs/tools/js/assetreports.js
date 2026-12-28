(function (w, d) {
    'use strict';
    var T = w.AemToolkit;

    // must match ReportDefinition.STANDARD_COLUMNS on the server
    var COLUMNS = [['path', 'Path', true], ['name', 'Name', false], ['title', 'Title', true], ['mimeType', 'MIME type', true],
        ['size', 'Size', true], ['created', 'Created', true], ['createdBy', 'Created by', false], ['modified', 'Modified', true],
        ['modifiedBy', 'Modified by', false], ['published', 'Published', true], ['expires', 'Expires', false], ['tags', 'Tags', false]];
    var OPS = [['equals', 'equals'], ['notequals', 'does not equal'], ['contains', 'contains'], ['startswith', 'starts with'],
        ['exists', 'exists'], ['notexists', 'does not exist']];

    function init(root) {
        var endpoint = T.endpoint(root.getAttribute('data-endpoint'));
        var q = function (r) { return T.q(root, r); };
        var errorBox = q('error');
        var filterRows = [];
        var panel = T.schedulesPanel(endpoint);

        // ---- columns ----
        var colBoxes = {};
        COLUMNS.forEach(function (c) {
            var cb = T.el('input', { type: 'checkbox' });
            cb.checked = c[2];
            colBoxes[c[0]] = cb;
            q('columns').appendChild(T.el('label', { class: 'tk-check' }, [cb, c[1]]));
        });

        // ---- filter rows ----
        function addFilter(prefill) {
            var prop = T.el('input', { class: 'tk-input', type: 'text', list: 'tk-metadata-fields', placeholder: 'property, e.g. brand', style: 'width:220px' });
            var op = T.el('select', { class: 'tk-select' }, OPS.map(function (o) { return T.el('option', { value: o[0], text: o[1] }); }));
            var val = T.el('input', { class: 'tk-input', type: 'text', placeholder: 'value', style: 'width:220px' });
            var row = { prop: prop, op: op, val: val };
            var rm = T.el('button', { class: 'tk-btn tk-btn--small', type: 'button', text: 'Remove', onclick: function () {
                filterRows.splice(filterRows.indexOf(row), 1);
                q('filters').removeChild(node);
            } });
            var node = T.el('div', { class: 'tk-filter' }, [prop, op, val, rm]);
            function sync() { val.hidden = op.value === 'exists' || op.value === 'notexists'; }
            op.addEventListener('change', sync);
            if (prefill) { prop.value = prefill; }
            sync();
            filterRows.push(row);
            q('filters').appendChild(node);
        }
        q('addfilter').addEventListener('click', function () { addFilter(); });
        addFilter();

        q('loadfields').addEventListener('click', function () {
            var path = T.pathValue(root.querySelector('[data-panel="report"]'), '/content/dam');
            q('fieldsinfo').textContent = 'Loading…';
            T.call(endpoint, 'fields', { query: { path: path } }).then(function (res) {
                var list = T.clear(q('fieldlist'));
                res.fields.forEach(function (f) { list.appendChild(T.el('option', { value: f.name, label: f.name + ' (' + f.count + ')' })); });
                q('fieldsinfo').textContent = res.fields.length + ' property names found in a sample of assets. Start typing in a filter to pick one.';
            }).catch(function (e) { q('fieldsinfo').textContent = ''; T.notify(e.message, 'error'); });
        });

        // ---- the report definition sent to the server ----
        function definition() {
            var filters = [];
            filterRows.forEach(function (r) {
                var p = r.prop.value.trim();
                if (p) { filters.push({ property: p, op: r.op.value, value: r.val.value }); }
            });
            var basis = q('datebasis').value;
            return {
                path: T.pathValue(root.querySelector('[data-panel="report"]'), '/content/dam'),
                keyword: q('keyword').value.trim(),
                mimePrefix: q('mime').value,
                includeContentFragments: q('cf').checked,
                dateBasis: basis,
                dateFrom: basis ? q('datefrom').value : '',
                dateTo: basis ? q('dateto').value : '',
                filters: filters,
                columns: COLUMNS.filter(function (c) { return colBoxes[c[0]].checked; }).map(function (c) { return c[0]; }),
                metadataColumns: q('metacols').value.split(',').map(function (s) { return s.trim(); }).filter(Boolean)
            };
        }

        function busy(btn, on) { btn.disabled = on; }

        q('run').addEventListener('click', function () {
            var btn = q('run');
            errorBox.hidden = true;
            busy(btn, true);
            q('resultinfo').textContent = 'Running…';
            T.call(endpoint, 'run', { json: definition() }).then(function (res) {
                var head = T.clear(q('head')), body = T.clear(q('rows'));
                head.appendChild(T.el('tr', {}, res.headers.map(function (h) { return T.el('th', { text: h }); })));
                res.rows.forEach(function (r) {
                    body.appendChild(T.el('tr', {}, r.map(function (c) { return T.el('td', { text: c }); })));
                });
                q('resultwrap').hidden = false;
                q('resultinfo').textContent = res.rows.length
                    ? 'Showing ' + res.rows.length + (res.truncated ? ' of ' + res.total + '+' : '') + ' matching assets.' +
                      (res.truncated ? ' Download the CSV for the full result.' : '')
                    : 'No assets match.';
            }).catch(function (e) {
                q('resultinfo').textContent = '';
                q('resultwrap').hidden = true;
                T.showError(errorBox, e.message);
            }).then(function () { busy(btn, false); });
        });

        q('export').addEventListener('click', function () {
            var btn = q('export');
            errorBox.hidden = true;
            busy(btn, true);
            T.call(endpoint, 'export', { json: definition(), ext: 'csv', raw: true })
                .then(function (r) { return r.blob(); })
                .then(function (b) { T.download(b, 'asset-report.csv'); })
                .catch(function (e) { T.showError(errorBox, e.message); })
                .then(function () { busy(btn, false); });
        });

        // ---- scheduling ----
        (function buildScheduleForm() {
            var title = T.el('input', { class: 'tk-input', type: 'text', value: 'Asset report', maxlength: '100' });
            var spec = T.scheduleFields();
            var create = T.el('button', { class: 'tk-btn tk-btn--primary', type: 'button', text: 'Create schedule', onclick: function () {
                var body = spec.read();
                body.title = title.value;
                body.definition = definition();
                create.disabled = true;
                T.call(endpoint, 'schedule', { json: body }).then(function () {
                    T.notify('Schedule created. Find it under the Schedules tab.', 'success');
                    q('schedbox').hidden = true;
                }).catch(function (e) { T.notify(e.status === 403 ? 'Only administrators can create schedules.' : e.message, 'error'); })
                    .then(function () { create.disabled = false; });
            } });
            q('schedform').appendChild(T.el('div', {}, [
                T.el('div', { class: 'tk-row' }, [T.el('label', { class: 'tk-field' }, [T.el('span', { text: 'Name' }), title])]),
                spec.node,
                T.el('div', { class: 'tk-actions' }, [create])
            ]));
            q('schedulelist').appendChild(panel.node);
        }());
        q('toggleschedule').addEventListener('click', function () { q('schedbox').hidden = !q('schedbox').hidden; });

        // ---- native AEM report IDs ----
        var savedReports = [];
        var reportSelect = q('aemreport');
        var reportInfo = q('aemreportinfo');
        var reportError = q('aemreporterror');
        var runAemReport = q('runaemreport');
        var scheduleAemReport = q('toggleaemschedule');
        var aemScheduleFields = T.scheduleFields();
        q('aemschedfields').appendChild(aemScheduleFields.node);

        function selectedAemReport() {
            return savedReports.filter(function (r) { return r.path === reportSelect.value; })[0] || null;
        }

        function updateAemReportSelection() {
            var report = selectedAemReport();
            runAemReport.disabled = !report || !report.supported;
            scheduleAemReport.disabled = !report || !report.supported;
            q('createaemschedule').disabled = !report || !report.supported;
            if (!report) {
                reportInfo.textContent = savedReports.length
                    ? 'Select a saved report to see its status.'
                    : 'No rerunnable reports found. Create one in AEM Assets Reports, then refresh.';
                return;
            }
            reportInfo.textContent = report.path + ' · ' + report.type + ' · ' + (report.status || 'not run') +
                (report.supported ? '' : ' · ' + report.reason);
            if (report.supported) {
                q('aemtitle').value = report.title + ' schedule';
            }
        }

        function refreshAemReports() {
            reportError.hidden = true;
            reportInfo.textContent = 'Loading saved AEM reports…';
            T.call(endpoint, 'aemreports').then(function (res) {
                savedReports = res.reports || [];
                T.clear(reportSelect);
                if (!savedReports.length) {
                    reportSelect.appendChild(T.el('option', { value: '', text: 'No saved AEM reports', disabled: true }));
                }
                savedReports.forEach(function (r) {
                    var option = T.el('option', {
                        value: r.path,
                        text: r.title + ' — ' + r.path + (r.supported ? '' : ' (unavailable)'),
                        disabled: !r.supported
                    });
                    reportSelect.appendChild(option);
                });
                var firstSupported = savedReports.filter(function (r) { return r.supported; })[0];
                if (firstSupported) { reportSelect.value = firstSupported.path; }
                updateAemReportSelection();
            }).catch(function (e) {
                savedReports = [];
                T.showError(reportError, e.message);
                reportInfo.textContent = '';
                runAemReport.disabled = true;
                scheduleAemReport.disabled = true;
                q('createaemschedule').disabled = true;
            });
        }

        reportSelect.addEventListener('change', updateAemReportSelection);
        q('refreshaemreports').addEventListener('click', refreshAemReports);
        q('runaemreport').addEventListener('click', function () {
            var report = selectedAemReport();
            if (!report || !report.supported) { return; }
            runAemReport.disabled = true;
            T.call(endpoint, 'rerun', { json: { reportId: report.path } }).then(function (res) {
                T.notify('Submitted native AEM report job: ' + res.reportId, 'success');
                refreshAemReports();
            }).catch(function (e) {
                T.showError(reportError, e.message);
            }).then(function () {
                runAemReport.disabled = !selectedAemReport() || !selectedAemReport().supported;
            });
        });
        q('toggleaemschedule').addEventListener('click', function () {
            q('aemschedbox').hidden = !q('aemschedbox').hidden;
        });
        q('createaemschedule').addEventListener('click', function () {
            var report = selectedAemReport();
            if (!report || !report.supported) { return; }
            var body = aemScheduleFields.read();
            body.title = q('aemtitle').value;
            body.reportId = report.path;
            var create = q('createaemschedule');
            create.disabled = true;
            T.call(endpoint, 'schedule', { json: body }).then(function () {
                T.notify('Native AEM report schedule created.', 'success');
                q('aemschedbox').hidden = true;
                panel.reload();
            }).catch(function (e) {
                T.showError(reportError, e.status === 403 ? 'Only administrators can create schedules.' : e.message);
            }).then(function () {
                create.disabled = !selectedAemReport() || !selectedAemReport().supported;
            });
        });

        T.tabs(root, function (name) {
            if (name === 'schedules') { panel.reload(); }
            if (name === 'aemreports') { refreshAemReports(); }
        });
    }

    function boot() {
        Array.prototype.forEach.call(d.querySelectorAll('[data-tk-tool="assetreports"]'), init);
    }
    if (d.readyState === 'loading') { d.addEventListener('DOMContentLoaded', boot); } else { boot(); }
}(window, document));
