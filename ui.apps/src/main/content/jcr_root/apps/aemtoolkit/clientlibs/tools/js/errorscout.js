(function (w, d) {
    'use strict';
    var T = w.AemToolkit;
    var ORDER = { CRITICAL: 0, HIGH: 1, MEDIUM: 2, LOW: 3 };

    function init(root) {
        var endpoint = T.endpoint(root.getAttribute('data-endpoint'));
        var aiOnly = root.getAttribute('data-tk-tool') === 'errorscoutai';
        var q = function (r) { return T.q(root, r); };
        var file = null, result = null, sortKey = 'priority', sortDir = 1, maxMb = 50;
        var aiReady = !aiOnly, activeJob = null, pollTimer = null, pollDelay = 2000;

        var dropzone = q('dropzone'), input = q('file'), analyze = q('analyze'), errorBox = q('error');

        // ---- config (also tells us whether the user is allowed in) ----
        T.call(endpoint, 'config').then(function (cfg) {
            maxMb = cfg.maxFileSizeMB;
            q('limits').textContent = 'Max size ' + maxMb + ' MB';
            q('aiwrap').hidden = aiOnly || !cfg.aiAvailable;
            if (aiOnly) {
                aiReady = cfg.aiAvailable;
                q('aiUnavailable').hidden = cfg.aiAvailable;
                updateAnalyzeButton();
            }
        }).catch(function (e) {
            if (e.status === 403) { q('denied').hidden = false; q('uploader').hidden = true; }
            else { T.showError(errorBox, e.message); }
        });

        function updateAnalyzeButton() {
            analyze.disabled = !file || !aiReady || (aiOnly && !q('aiConsentCheck').checked);
        }

        // ---- choosing a file ----
        function choose(f) {
            errorBox.hidden = true;
            if (!f) { return; }
            if (f.size > maxMb * 1048576) { T.showError(errorBox, 'File is larger than ' + maxMb + ' MB.'); return; }
            file = f;
            q('filename').textContent = f.name;
            q('filesize').textContent = T.bytes(f.size);
            q('selected').hidden = false;
            updateAnalyzeButton();
        }
        function clearFile() { file = null; input.value = ''; q('selected').hidden = true; updateAnalyzeButton(); }

        dropzone.addEventListener('click', function () { input.click(); });
        dropzone.addEventListener('keydown', function (e) { if (e.key === 'Enter' || e.key === ' ') { e.preventDefault(); input.click(); } });
        dropzone.addEventListener('dragover', function (e) { e.preventDefault(); dropzone.classList.add('tk-dropzone--over'); });
        dropzone.addEventListener('dragleave', function () { dropzone.classList.remove('tk-dropzone--over'); });
        dropzone.addEventListener('drop', function (e) {
            e.preventDefault();
            dropzone.classList.remove('tk-dropzone--over');
            choose(e.dataTransfer.files[0]);
        });
        input.addEventListener('change', function () { choose(input.files[0]); });
        q('remove').addEventListener('click', clearFile);
        if (aiOnly) { q('aiConsentCheck').addEventListener('change', updateAnalyzeButton); }

        // ---- upload + analyse ----
        analyze.addEventListener('click', function () {
            if (!file || !aiReady || (aiOnly && !q('aiConsentCheck').checked)) { return; }
            errorBox.hidden = true;
            analyze.disabled = true;
            var progress = q('progress'), bar = q('bar'), text = q('progresstext');
            progress.hidden = false;
            bar.style.width = '0';
            text.textContent = 'Uploading…';

            var form = new FormData();
            form.append('logfile', file);
            if (aiOnly) { form.append('consent', 'true'); }
            else { form.append('useAI', String(q('useai').checked)); }
            var xhr = new XMLHttpRequest();
            xhr.open('POST', endpoint + '.analyze.json');
            // AEM injects the CSRF header for XHR; adding it here would duplicate the token.
            xhr.upload.onprogress = function (e) {
                if (e.lengthComputable) {
                    bar.style.width = Math.round(e.loaded / e.total * 100) + '%';
                    if (e.loaded === e.total) { text.textContent = 'Analysing…'; }
                }
            };
            xhr.onload = function () {
                var body = {};
                try { body = JSON.parse(xhr.responseText); } catch (x) { /* non-JSON error page */ }
                if (aiOnly && xhr.status === 202 && body.jobId) {
                    activeJob = body.jobId;
                    pollDelay = 2000;
                    q('uploader').hidden = true;
                    text.textContent = 'Queued for AI analysis…';
                    poll(activeJob);
                    return;
                }
                progress.hidden = true;
                analyze.disabled = false;
                if (xhr.status === 200) { show(body); }
                else {
                    if (aiOnly) { q('uploader').hidden = false; }
                    T.showError(errorBox, body.error || T.noServiceMessage(xhr.status, (xhr.getResponseHeader('Content-Type') || '').indexOf('json') >= 0));
                }
            };
            xhr.onerror = function () {
                progress.hidden = true;
                q('uploader').hidden = false;
                updateAnalyzeButton();
                T.showError(errorBox, 'Network error while uploading.');
            };
            xhr.send(form);
        });

        function poll(jobId) {
            if (activeJob !== jobId) { return; }
            T.call(endpoint, 'status', { query: { jobId: jobId } }).then(function (state) {
                if (activeJob !== jobId) { return; }
                var total = state.totalErrors || 0;
                var completed = state.completedErrors || 0;
                q('bar').style.width = total ? Math.round(completed / total * 100) + '%' : '100%';
                if (state.status === 'COMPLETED') {
                    activeJob = null;
                    q('progress').hidden = true;
                    show(state.result);
                    return;
                }
                if (state.status === 'FAILED') {
                    activeJob = null;
                    q('progress').hidden = true;
                    q('uploader').hidden = false;
                    updateAnalyzeButton();
                    T.showError(errorBox, state.error || 'AI analysis failed. No recommendations were returned.');
                    return;
                }
                q('progresstext').textContent = state.status === 'PROCESSING'
                    ? 'AI recommendations generated for ' + completed + ' of ' + total + ' errors…'
                    : 'Queued for AI analysis…';
                pollTimer = setTimeout(function () { poll(jobId); }, 2000);
            }).catch(function (e) {
                if (activeJob !== jobId) { return; }
                if (e.status && e.status < 500) {
                    activeJob = null;
                    q('progress').hidden = true;
                    q('uploader').hidden = false;
                    updateAnalyzeButton();
                    T.showError(errorBox, e.message);
                    return;
                }
                q('progresstext').textContent = 'Connection interrupted; retrying analysis status…';
                pollTimer = setTimeout(function () { poll(jobId); }, pollDelay);
                pollDelay = Math.min(pollDelay * 2, 15000);
            });
        }

        // ---- results ----
        function show(r) {
            result = r;
            q('uploader').hidden = true;
            q('results').hidden = false;
            q('resulttitle').textContent = 'Results for ' + r.fileName;
            var stats = T.clear(q('stats'));
            [['Unique errors', r.totalErrors, ''], ['Occurrences', r.totalOccurrences, ''], ['Critical', r.criticalCount, 'CRITICAL'],
                ['High', r.highCount, 'HIGH'], ['Medium', r.mediumCount, 'MEDIUM'], ['Low', r.lowCount, 'LOW']].forEach(function (s) {
                stats.appendChild(T.el('div', { class: 'tk-stat tk-stat--' + s[2] }, [T.el('b', { text: String(s[1]) }), s[0]]));
            });
            q('summary').textContent = (r.aiUsed ? 'AI summary: ' : '') + (r.overallSummary || '');
            q('truncated').hidden = !r.truncated;
            render();
        }

        function visible() {
            var term = q('search').value.trim().toLowerCase(), pr = q('priority').value;
            return result.errors.filter(function (e) {
                return (!pr || e.priority === pr) && (!term || (e.errorMessage || '').toLowerCase().indexOf(term) >= 0);
            }).sort(function (a, b) {
                var x, y;
                if (sortKey === 'priority') { x = ORDER[a.priority]; y = ORDER[b.priority]; }
                else if (sortKey === 'frequency') { x = a.frequency; y = b.frequency; }
                else { x = String(a[sortKey] || '').toLowerCase(); y = String(b[sortKey] || '').toLowerCase(); }
                return (x < y ? -1 : x > y ? 1 : 0) * sortDir;
            });
        }

        function render() {
            var tbody = T.clear(q('rows'));
            var list = visible();
            if (!list.length) {
                tbody.appendChild(T.el('tr', {}, [T.el('td', { colspan: '6', text: 'No errors match.' })]));
                return;
            }
            list.forEach(function (e) {
                var detail = T.el('tr', { class: 'tk-detail', hidden: true }, [T.el('td', { colspan: '6' }, detailNodes(e))]);
                var btn = T.el('button', { class: 'tk-btn tk-btn--small', type: 'button', text: 'Details', onclick: function () {
                    detail.hidden = !detail.hidden;
                } });
                tbody.appendChild(T.el('tr', {}, [
                    T.el('td', {}, [T.el('span', { class: 'tk-badge tk-badge--' + e.priority, text: e.priority })]),
                    T.el('td', { class: 'tk-num', text: String(e.frequency) }),
                    T.el('td', { text: e.errorCategory || '' }),
                    T.el('td', { class: 'tk-msg', title: e.errorMessage || '', text: e.errorMessage || '' }),
                    T.el('td', { text: e.timestamp || '' }),
                    T.el('td', {}, [btn])
                ]));
                tbody.appendChild(detail);
            });
        }

        function detailNodes(e) {
            var nodes = [];
            nodes.push(T.el('p', {}, [T.el('b', { text: 'Message: ' }), e.errorMessage || '']));
            if (e.sourceFile) { nodes.push(T.el('p', {}, [T.el('b', { text: 'Source: ' }), e.sourceFile + ' (log line ' + e.lineNumber + ')'])); }
            if (e.recommendations && e.recommendations.length) {
                nodes.push(T.el('h3', { text: e.aiAnalysis ? 'AI recommendations' : 'Recommendations' }));
                nodes.push(T.el('ol', {}, e.recommendations.map(function (r) { return T.el('li', { text: r }); })));
            }
            if (e.stackTrace) {
                nodes.push(T.el('h3', { text: 'Stack trace' }));
                nodes.push(T.el('pre', { class: 'tk-pre', text: e.stackTrace }));
            }
            return nodes;
        }

        Array.prototype.forEach.call(root.querySelectorAll('th[data-sort]'), function (th) {
            th.addEventListener('click', function () {
                var k = th.getAttribute('data-sort');
                sortDir = (sortKey === k) ? -sortDir : 1;
                sortKey = k;
                render();
            });
        });
        q('search').addEventListener('input', render);
        q('priority').addEventListener('change', render);

        q('exportcsv').addEventListener('click', function () {
            var lines = [['Priority', 'Count', 'Category', 'Level', 'Message', 'Last seen', 'Source', 'Recommendations']
                .map(T.csvCell).join(',')];
            visible().forEach(function (e) {
                lines.push([e.priority, e.frequency, e.errorCategory, e.logLevel, e.errorMessage, e.timestamp, e.sourceFile,
                    (e.recommendations || []).join(' | ')].map(T.csvCell).join(','));
            });
            T.download(new Blob(['\uFEFF' + lines.join('\r\n')], { type: 'text/csv;charset=utf-8' }), 'error-scout.csv');
        });
        q('again').addEventListener('click', function () {
            activeJob = null;
            if (pollTimer) { clearTimeout(pollTimer); }
            result = null;
            clearFile();
            q('results').hidden = true;
            q('progress').hidden = true;
            q('uploader').hidden = false;
            errorBox.hidden = true;
            if (aiOnly) { q('aiConsentCheck').checked = false; }
        });
    }

    function boot() {
        Array.prototype.forEach.call(d.querySelectorAll('[data-tk-tool="errorscout"], [data-tk-tool="errorscoutai"]'), init);
    }
    if (d.readyState === 'loading') { d.addEventListener('DOMContentLoaded', boot); } else { boot(); }
}(window, document));
