(function (w, d) {
    'use strict';
    var T = w.AemToolkit;

    function init(root) {
        var endpoint = T.endpoint(root.getAttribute('data-endpoint'));
        var q = function (r) { return T.q(root, r); };

        var found = [];                 // unused assets from the current scan
        var picked = {};                // path -> true
        var emptyMessage = 'No unused assets found yet.';
        var archived = [];
        var pickedArchived = {};
        var stopRequested = false;
        var panel = T.schedulesPanel(endpoint);

        // ---------- find & archive ----------
        var scanBtn = q('scan'), stopBtn = q('stop'), archiveBtn = q('archivebtn'), errorBox = q('error');

        function count(o) { return Object.keys(o).length; }

        scanBtn.addEventListener('click', function () {
            var path = T.pathValue(root.querySelector('[data-panel="find"]'), '/content/dam');
            var age = parseInt(q('age').value, 10) || 0;
            found = []; picked = {}; stopRequested = false;
            emptyMessage = 'No unused assets found yet.';
            errorBox.hidden = true;
            scanBtn.disabled = true; stopBtn.hidden = false;
            q('found').hidden = false;
            renderFound();

            var examined = 0;
            (function next(offset) {
                T.call(endpoint, 'scan', { query: { path: path, offset: offset, olderThanDays: age } }).then(function (res) {
                    examined += res.scanned;
                    found = found.concat(res.items);
                    if (res.done) {
                        emptyMessage = examined === 0
                            ? 'No DAM assets found under ' + path + '; verify the folder path and asset access.'
                            : 'No unused assets found in this scan.';
                    }
                    q('scanstatus').textContent = 'Examined ' + examined + (res.total > examined ? ' of about ' + res.total : '') +
                        ' assets · ' + found.length + ' unused so far' + (res.done ? ' · done' : '…');
                    renderFound();
                    if (!res.done && !stopRequested) { next(res.nextOffset); } else { finish(); }
                }).catch(function (e) { T.showError(errorBox, e.message); finish(); });
            }(0));

            function finish() {
                scanBtn.disabled = false; stopBtn.hidden = true;
                if (stopRequested) { q('scanstatus').textContent += ' (stopped)'; }
            }
        });
        stopBtn.addEventListener('click', function () { stopRequested = true; });

        function renderFound() {
            var tbody = T.clear(q('foundrows'));
            found.forEach(function (a) {
                var cb = T.el('input', { type: 'checkbox', 'aria-label': 'Select ' + a.path });
                cb.checked = !!picked[a.path];
                cb.addEventListener('change', function () { if (cb.checked) { picked[a.path] = true; } else { delete picked[a.path]; } updateSel(); });
                tbody.appendChild(T.el('tr', {}, [
                    T.el('td', {}, [cb]),
                    T.el('td', { text: a.title }),
                    T.el('td', { class: 'tk-path', text: a.path }),
                    T.el('td', { class: 'tk-num', text: T.bytes(a.size) }),
                    T.el('td', { text: T.date(a.created) }),
                    T.el('td', { text: T.date(a.lastModified) }),
                    T.el('td', {}, a.published ? [T.el('span', { class: 'tk-badge tk-badge--pub', text: 'Published' })] : [])
                ]));
            });
            if (!found.length) {
                tbody.appendChild(T.el('tr', {}, [T.el('td', { colspan: '7', class: 'tk-muted', text: emptyMessage })]));
            }
            updateSel();
        }

        function updateSel() {
            var n = count(picked);
            archiveBtn.disabled = n === 0;
            q('selcount').textContent = n ? n + ' selected' : '';
            q('selectall').checked = found.length > 0 && n === found.length;
        }
        q('selectall').addEventListener('change', function (e) {
            picked = {};
            if (e.target.checked) { found.forEach(function (a) { picked[a.path] = true; }); }
            renderFound();
        });

        archiveBtn.addEventListener('click', function () {
            var paths = Object.keys(picked);
            if (!paths.length) { return; }
            if (!w.confirm('Move ' + paths.length + ' asset(s) to the archive?\n\nPublished assets are unpublished first. ' +
                'You can restore them from the Archive tab.')) { return; }
            archiveBtn.disabled = true;
            runInChunks(paths, 50, 'archive').then(function (all) {
                var movedSet = {};
                all.moved.forEach(function (m) { movedSet[m.from] = true; });
                found = found.filter(function (a) { return !movedSet[a.path]; });
                picked = {};
                renderFound();
                if (all.moved.length) { T.notify(all.moved.length + ' asset(s) archived.', 'success'); }
                if (all.failed.length) {
                    T.showError(errorBox, all.failed.length + ' failed: ' + all.failed.slice(0, 5).map(function (f) { return f.path + ' (' + f.error + ')'; }).join('; '));
                }
            }).catch(function (e) { T.showError(errorBox, e.message); updateSel(); });
        });

        /** POSTs {paths} in chunks, merging the {moved, failed} reports. */
        function runInChunks(paths, size, selector) {
            var all = { moved: [], failed: [] };
            var chain = Promise.resolve();
            for (var i = 0; i < paths.length; i += size) {
                (function (chunk) {
                    chain = chain.then(function () {
                        return T.call(endpoint, selector, { json: { paths: chunk } }).then(function (r) {
                            all.moved = all.moved.concat(r.moved);
                            all.failed = all.failed.concat(r.failed);
                        });
                    });
                }(paths.slice(i, i + size)));
            }
            return chain.then(function () { return all; });
        }

        // ---------- archive tab ----------
        var restoreBtn = q('restorebtn');
        function loadArchive() {
            q('archiveerror').hidden = true;
            T.call(endpoint, 'archived', { query: { limit: 500 } }).then(function (res) {
                q('archivepath').textContent = res.archivePath;
                archived = res.items; pickedArchived = {};
                renderArchive();
            }).catch(function (e) { T.showError(q('archiveerror'), e.message); });
        }
        function renderArchive() {
            var tbody = T.clear(q('archiverows'));
            archived.forEach(function (a) {
                var cb = T.el('input', { type: 'checkbox', 'aria-label': 'Select ' + a.path });
                cb.checked = !!pickedArchived[a.path];
                cb.addEventListener('change', function () { if (cb.checked) { pickedArchived[a.path] = true; } else { delete pickedArchived[a.path]; } restoreBtn.disabled = count(pickedArchived) === 0; });
                tbody.appendChild(T.el('tr', {}, [
                    T.el('td', {}, [cb]),
                    T.el('td', { class: 'tk-path', text: a.path }),
                    T.el('td', { class: 'tk-path', text: a.originalPath || '(unknown)' }),
                    T.el('td', { text: a.archivedBy || '' }),
                    T.el('td', { text: T.date(a.archivedOn) })
                ]));
            });
            if (!archived.length) {
                tbody.appendChild(T.el('tr', {}, [T.el('td', { colspan: '5', class: 'tk-muted', text: 'The archive is empty.' })]));
            }
            restoreBtn.disabled = count(pickedArchived) === 0;
        }
        q('selectallarchived').addEventListener('change', function (e) {
            pickedArchived = {};
            if (e.target.checked) { archived.forEach(function (a) { pickedArchived[a.path] = true; }); }
            renderArchive();
        });
        q('reloadarchive').addEventListener('click', loadArchive);
        restoreBtn.addEventListener('click', function () {
            var paths = Object.keys(pickedArchived);
            if (!paths.length || !w.confirm('Restore ' + paths.length + ' asset(s) to their original location?')) { return; }
            restoreBtn.disabled = true;
            runInChunks(paths, 50, 'restore').then(function (all) {
                if (all.moved.length) { T.notify(all.moved.length + ' asset(s) restored.', 'success'); }
                if (all.failed.length) { T.showError(q('archiveerror'), all.failed.length + ' failed: ' + all.failed.slice(0, 5).map(function (f) { return f.path + ' (' + f.error + ')'; }).join('; ')); }
                loadArchive();
            }).catch(function (e) { T.showError(q('archiveerror'), e.message); loadArchive(); });
        });

        // ---------- schedules tab ----------
        (function buildScheduleForm() {
            var title = T.el('input', { class: 'tk-input', type: 'text', value: 'Archive unused assets', maxlength: '100' });
            var path = T.el('input', { class: 'tk-input', type: 'text', value: '/content/dam' });
            var age = T.el('input', { class: 'tk-input', type: 'number', min: '0', value: '30', style: 'width:6rem' });
            var spec = T.scheduleFields();
            var create = T.el('button', { class: 'tk-btn tk-btn--primary', type: 'button', text: 'Create schedule', onclick: function () {
                var body = spec.read();
                body.title = title.value; body.path = path.value.trim(); body.olderThanDays = parseInt(age.value, 10) || 0;
                create.disabled = true;
                T.call(endpoint, 'schedule', { json: body }).then(function () {
                    T.notify('Schedule created.', 'success');
                    panel.reload();
                }).catch(function (e) { T.notify(e.status === 403 ? 'Only administrators can create schedules.' : e.message, 'error'); })
                    .then(function () { create.disabled = false; });
            } });
            q('scheduleform').appendChild(T.el('div', { class: 'tk-card' }, [
                T.el('div', { class: 'tk-row' }, [
                    T.el('label', { class: 'tk-field' }, [T.el('span', { text: 'Name' }), title]),
                    T.el('label', { class: 'tk-field', style: 'min-width:260px' }, [T.el('span', { text: 'Folder (under /content/dam)' }), path]),
                    T.el('label', { class: 'tk-field' }, [T.el('span', { text: 'Older than (days)' }), age])
                ]),
                spec.node,
                T.el('div', { class: 'tk-actions' }, [create])
            ]));
            q('schedulelist').appendChild(panel.node);
        }());

        T.tabs(root, function (name) {
            if (name === 'archive') { loadArchive(); }
            if (name === 'schedules') { panel.reload(); }
        });
    }

    function boot() {
        Array.prototype.forEach.call(d.querySelectorAll('[data-tk-tool="unusedassets"]'), init);
    }
    if (d.readyState === 'loading') { d.addEventListener('DOMContentLoaded', boot); } else { boot(); }
}(window, document));
