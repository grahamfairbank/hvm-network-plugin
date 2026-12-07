/* hvm-network: browser side of the HVM Network Topology tabs (v0.1).
 * Loaded on every page by HvmNetworkUiLoaderProvider for users with Read. Each tab renders an empty shell
 * (.hvmnet-shell[data-hvmnet-view][data-hvmnet-id]); this script fills it from the plugin's own same-origin JSON routes
 * once the shell is in the page, and only on the page the shell belongs to.
 *   cluster: Network topology (VLAN lanes across hosts, uplinks, VMs) and Compare hosts
 *   host:    Host ports (uplink, link, speed, cable, upstream; capture and blink)
 *   vm:      VM path (NICs, VLANs, host uplink, physical ports; where the VM can run)
 * Everything is built with DOM methods and textContent: no server or host text is ever parsed as HTML. Every request
 * sends X-Requested-With; actions are POSTs that also carry Morpheus's CSRF token. Host Profile status is read with
 * the user's own session from Morpheus's REST API (the Plugin API has no Host Profile service yet). */
(function () {
  'use strict';
  if (window.__hvmNetwork) return;
  window.__hvmNetwork = true;
  var API = '/plugin/hvmNetwork';
  var ID = /^\d{1,18}$/;
  var SIGN_IN = 'Reload the page and sign in again.';
  var COLORS = ['#7b8ce8', '#a678d8', '#3f9e8c', '#c2410c', '#2f7fbf', '#b5487a', '#7a8c2a', '#a36a00', '#4b5f9e', '#3d7f3d'];
  var SOFT = ['#e7ebfb', '#f1e9fa', '#e2f2ee', '#fbe7dc', '#e1edf8', '#f7e4ec', '#eef2dd', '#f7ecd6', '#e5e9f4', '#e3efe3'];

  // ---------------------------------------------------------------- plumbing

  function request(method, path, params) {
    var headers = { 'Accept': 'application/json', 'X-Requested-With': 'XMLHttpRequest' };
    var opts = { method: method, credentials: 'same-origin', headers: headers };
    var start = Promise.resolve(null);
    if (method === 'POST') {
      start = getCsrf().then(function (c) { if (c) headers[c.header] = c.token; });
      headers['Content-Type'] = 'application/x-www-form-urlencoded';
      opts.body = new URLSearchParams(params || {}).toString();
    }
    return start.then(function () { return fetch(path, opts); }).then(function (r) {
      if (r.redirected) throw new Error(SIGN_IN);
      return r.text().then(function (t) {
        var body = null;
        try { body = JSON.parse(t); } catch (e) { body = null; }
        // ok:false is an error even with HTTP 200 (Morpheus may not apply the route's status); pending means the
        // server is still reading and the caller should ask again.
        if (r.status === 200 && body && typeof body === 'object' && (body.ok === true || body.pending === true || body.success === true)) return body;
        var why = (body && body.error) ? String(body.error) : (r.status === 200 ? 'the answer was not JSON' : 'HTTP ' + r.status);
        var err = new Error(String(why).replace(/\s+/g, ' ').trim().slice(0, 200));
        err.status = r.status;
        throw err;
      });
    });
  }
  function get(path) { return request('GET', API + path); }
  function post(path, params) { return request('POST', API + path, params); }

  /** Pending inventory: ask again every 5 s, up to 8 times. */
  function getReady(path, tries) {
    return get(path).then(function (b) {
      if (!b.pending) return b;
      if ((tries || 0) >= 8) throw new Error('The inventory is taking a long time. Reload the tab in a minute.');
      return new Promise(function (res) { setTimeout(res, 5000); }).then(function () { return getReady(path, (tries || 0) + 1); });
    });
  }

  function csrfFromMeta(doc) {
    var m = doc.querySelector('meta[name="_csrf"]');
    if (!m || !m.getAttribute('content')) return null;
    var h = doc.querySelector('meta[name="_csrf_header"]');
    return { header: (h && h.getAttribute('content')) || 'X-XSRF-TOKEN', token: m.getAttribute('content') };
  }
  var csrfPromise = null;
  /** Morpheus's CSRF token: from this page's meta tag, or from a Morpheus page fetched once (same pattern as the owner's COM plugin). */
  function getCsrf() {
    if (csrfPromise) return csrfPromise;
    var here = csrfFromMeta(document);
    if (here) return (csrfPromise = Promise.resolve(here));
    csrfPromise = ['/operations/dashboard', '/'].reduce(function (prev, url) {
      return prev.then(function (found) {
        if (found) return found;
        return fetch(url, { credentials: 'same-origin', headers: { Accept: 'text/html' } })
          .then(function (r) { return r.ok ? r.text() : ''; })
          .then(function (html) { return html ? csrfFromMeta(new DOMParser().parseFromString(html, 'text/html')) : null; })
          .catch(function () { return null; });
      });
    }, Promise.resolve(null));
    return csrfPromise;
  }

  function el(tag, attrs, kids) {
    var e = document.createElement(tag);
    if (attrs) Object.keys(attrs).forEach(function (k) {
      var v = attrs[k];
      if (v == null || v === false) return;
      if (k === 'text') e.textContent = String(v);
      else if (k === 'cls') e.className = v;
      else if (k === 'on') Object.keys(v).forEach(function (ev) { e.addEventListener(ev, v[ev]); });
      else if (k === 'style') Object.keys(v).forEach(function (s) { e.style[s] = v[s]; });
      else e.setAttribute(k, v === true ? '' : String(v));
    });
    (kids || []).forEach(function (c) { if (c != null && c !== false) e.appendChild(typeof c === 'string' || typeof c === 'number' ? document.createTextNode(String(c)) : c); });
    return e;
  }
  function svg(tag, attrs) {
    var e = document.createElementNS('http://www.w3.org/2000/svg', tag);
    Object.keys(attrs || {}).forEach(function (k) { if (k === 'text') e.textContent = attrs[k]; else e.setAttribute(k, String(attrs[k])); });
    return e;
  }
  function clear(n) { while (n.firstChild) n.removeChild(n.firstChild); }
  function btn(text, onClick, cls, title) { return el('button', { type: 'button', cls: 'hvmnet-btn ' + (cls || ''), text: text, title: title, on: { click: onClick } }); }
  function serverLink(id, text) { return el('a', { href: '/infrastructure/servers/' + (ID.test(String(id)) ? id : ''), text: text }); }
  function err(text) { return el('div', { cls: 'hvmnet-err', role: 'alert', text: text }); }
  function busy(text) { return el('p', { cls: 'hvmnet-muted' }, [el('span', { cls: 'hvmnet-busy', 'aria-hidden': 'true' }), text]); }

  function age(ms) {
    if (ms == null) return '';
    var s = Math.round(ms / 1000);
    if (s < 60) return s + ' s ago';
    if (s < 3600) return Math.round(s / 60) + ' min ago';
    return Math.round(s / 3600) + ' h ago';
  }
  function speed(mbps) {
    if (!mbps) return '';
    return mbps >= 1000 ? (mbps / 1000) + ' Gb' : mbps + ' Mb';
  }
  function powerText(p) { return p === 'on' ? 'Running' : p === 'off' ? 'Stopped' : p === 'suspended' ? 'Suspended' : 'Unknown'; }
  function plural(n, one, many) { return n + ' ' + (n === 1 ? one : (many || one + 's')); }
  function sq(state, label) {
    return el('span', { cls: 'hvmnet-num' }, [el('span', { cls: 'hvmnet-sq ' + (state === 'all' || state === 'up' ? '' : state), 'aria-hidden': 'true' }), label]);
  }
  function laneTitle(l) { return l.vlanId ? String(l.vlanId) : 'Untagged'; }
  function readingText(r) {
    if (!r || r.state === 'none') return 'Not read yet';
    if (r.state === 'error') return 'Reading failed: ' + (r.error || '');
    return 'Read ' + age(r.ageMs);
  }

  /** Host Profile status per host, read with the user's own session; {} when there is none or it can't be read. */
  function profiles(clusterId) {
    return fetch('/api/clusters/' + clusterId + '/host-profile/compliance', { credentials: 'same-origin', headers: { Accept: 'application/json', 'X-Requested-With': 'XMLHttpRequest' } })
      .then(function (r) { return r.ok && !r.redirected ? r.json() : null; })
      .then(function (b) {
        var out = {};
        if (!b || !b.success) return out;
        (b.hosts || []).forEach(function (h) {
          var bad = (h.remediableViolations || 0) + (h.manualViolations || 0);
          out[h.serverId] = { name: String(b.profileName || ''), id: b.profileId, compliant: h.compliant === true, status: String(h.status || ''), bad: bad };
        });
        return out;
      })
      .catch(function () { return {}; });
  }
  function profileLine(p) {
    if (!p) return el('span', { cls: 'hvmnet-muted', text: 'No Host Profile status' });
    var s = el('span', null, ['Host profile ', el('b', { text: p.name }), ': ']);
    if (p.compliant) s.appendChild(document.createTextNode('compliant'));
    else s.appendChild(el('span', { cls: 'hvmnet-res diff', text: p.bad ? plural(p.bad, 'item') + ' out of compliance' : (p.status || 'not compliant') }));
    return s;
  }

  // ---------------------------------------------------------------- cluster: Network topology

  function clusterView(shell, clusterId) {
    var state = { topo: null, filter: {}, q: { vlan: '', host: '', vm: '' }, pick: {}, showAll: {}, profiles: {}, mode: 'topology', reading: false, error: null };

    function load(fresh) {
      return getReady('/topology?clusterId=' + clusterId + (fresh ? '&fresh=1' : '')).then(function (t) { state.topo = t; state.error = null; render(); });
    }
    function readHosts(fresh) {
      state.reading = true; render();
      return get('/read?clusterId=' + clusterId + (fresh ? '&fresh=1' : '')).then(function (r) {
        state.readFail = (r.hosts || []).filter(function (h) { return !h.ok; });
      }).catch(function (e) { state.readFail = [{ hostName: 'All hosts', error: e.message }]; })
        .then(function () { state.reading = false; return load(false); });
    }

    function render() {
      clear(shell);
      if (state.error) { shell.appendChild(err(state.error)); return; }
      if (!state.topo) { shell.appendChild(busy('Reading the cluster inventory…')); return; }
      if (state.mode === 'compare') return renderCompare();
      var t = state.topo;
      var lanes = t.lanes || [];
      lanes.forEach(function (l, i) { l.color = COLORS[i % COLORS.length]; l.soft = SOFT[i % SOFT.length]; });
      var laneById = {}; lanes.forEach(function (l) { laneById[l.id] = l; });
      var filtering = Object.keys(state.filter).length > 0;
      var inFilter = function (id) { return !filtering || !!state.filter[id]; };

      var warnings = (t.warnings || []).length;
      var head = el('div', { cls: 'hvmnet-head' }, [
        warnings ? el('span', { cls: 'hvmnet-chip warn', text: plural(warnings, 'network warning') }) : el('span', { cls: 'hvmnet-chip', text: 'No network warnings' }),
        el('span', { text: plural((t.hosts || []).length, 'host') }),
        el('span', { text: plural(lanes.filter(function (l) { return l.vlanId; }).length, 'VLAN') }),
        el('span', { text: plural(t.vmsTotal || 0, 'VM') }),
        el('span', { cls: 'hvmnet-spacer' }),
        state.reading ? busy('Reading the hosts…') : el('span', { cls: 'hvmnet-small', text: 'Inventory ' + age(t.inventoryAgeMs) }),
        btn('Read hosts again', function () { readHosts(true); }, '', 'Read link, bonds, cables and neighbors from every host now'),
      ]);
      shell.appendChild(head);
      if (t.virtualSwitchesAvailable === false) shell.appendChild(err('This Morpheus version gives no virtual switch data. HVM Network Topology needs Morpheus 9.1 or later.'));
      (state.readFail || []).forEach(function (f) { shell.appendChild(err((f.hostName || 'A host') + ': ' + (f.error || 'reading failed'))); });
      if (t.truncated) shell.appendChild(el('p', { cls: 'hvmnet-small', text: 'This cluster has more VMs than the page loads; some are not shown.' }));
      if (t.someVmsHidden) shell.appendChild(el('p', { cls: 'hvmnet-small', text: 'Some VMs belong to other tenants and are not shown.' }));

      var filterNames = lanes.filter(function (l) { return state.filter[l.id]; }).map(function (l) { return l.vlanId ? 'VLAN ' + l.vlanId : l.label; });
      shell.appendChild(el('div', { cls: 'hvmnet-bar' }, [
        el('b', { text: filtering ? 'Filter: ' + filterNames.join(', ') + ' only' : 'All VLANs' }),
        filtering ? btn('Clear filter', function () { state.filter = {}; render(); }) : null,
        el('span', { cls: 'hvmnet-legend' }, ['Link', sq('all', 'All ports up'), sq('some', 'Some ports down'), sq('none', 'Down'), sq('unknown', 'Not read'),
          filtering ? 'Faded means outside the VLAN filter, not down.' : null]),
      ]));

      var side = el('div', { cls: 'hvmnet-side' });
      var main = el('div', { cls: 'hvmnet-main' });
      shell.appendChild(el('div', { cls: 'hvmnet-layout' }, [side, main]));

      // Side: VLANs, hosts, VMs.
      side.appendChild(el('h4', { text: 'VLANs' }));
      side.appendChild(search('vlan', 'Search VLAN'));
      var qv = state.q.vlan.toLowerCase();
      lanes.filter(function (l) { return !qv || (String(l.vlanId || '') + ' ' + l.label).toLowerCase().indexOf(qv) >= 0; }).forEach(function (l) {
        var on = !!state.filter[l.id];
        side.appendChild(el('button', { type: 'button', cls: 'hvmnet-vlan', 'aria-pressed': on ? 'true' : 'false', style: { background: on ? l.color : l.soft, color: on ? '#fff' : l.color },
          title: (l.switchName ? 'On ' + l.switchName : 'No virtual switch') + (l.hostTraffic ? ' · also ' + l.hostTraffic : ''),
          on: { click: function () { if (state.filter[l.id]) delete state.filter[l.id]; else state.filter[l.id] = true; render(); } } }, [
          el('span', { cls: 'box', 'aria-hidden': 'true', style: { borderColor: on ? '#fff' : l.color } }),
          el('span', { cls: 'vid', text: laneTitle(l), style: { color: on ? '#fff' : 'inherit' } }),
          el('span', { cls: 'name', text: l.label, style: { color: on ? '#fff' : '#1b2430' } }),
        ]));
      });
      side.appendChild(el('h4', { text: 'Hosts' }));
      var picked = Object.keys(state.pick).filter(function (k) { return state.pick[k]; });
      side.appendChild(btn('Compare selected (' + picked.length + ')', function () { state.mode = 'compare'; state.cmp = null; render(); }, 'primary', picked.length < 2 ? 'Tick Compare on two or more hosts' : null));
      if (picked.length < 2) side.lastChild.disabled = true;
      side.appendChild(el('div', { style: { height: '6px' } }));
      side.appendChild(search('host', 'Search host'));
      side.appendChild(el('h4', { text: 'VMs' }));
      side.appendChild(search('vm', 'Search VM or IP'));

      // Main: corporate network, lanes, hosts.
      main.appendChild(el('div', { cls: 'hvmnet-corp' }, [el('b', { text: 'Corporate network' }), el('span', { text: 'Everything outside HVM. Switch names appear as text on each port.' })]));
      var qh = state.q.host.toLowerCase(), qm = state.q.vm.toLowerCase();
      var hosts = (t.hosts || []).filter(function (h) { return !qh || String(h.name).toLowerCase().indexOf(qh) >= 0; });
      if (qm) hosts = hosts.filter(function (h) { return (h.vms || []).some(vmMatch); });
      function vmMatch(v) { return String(v.name).toLowerCase().indexOf(qm) >= 0 || (v.nics || []).some(function (n) { return n.ip && String(n.ip).indexOf(qm) >= 0; }); }
      if (!hosts.length) { main.appendChild(el('p', { cls: 'hvmnet-muted', text: 'No host matches.' })); return; }

      var COL = 360, GAP = 16, LANE = 26, TOP = 14;
      var width = hosts.length * COL + (hosts.length - 1) * GAP;
      var lanesShown = lanes.filter(function (l) { return hosts.some(function (h) { return (h.rows || []).some(function (r) { return r.laneId === l.id; }); }); });
      var height = TOP + lanesShown.length * LANE + 8;
      var s = svg('svg', { cls: 'hvmnet-lanes', width: width, height: height, viewBox: '0 0 ' + width + ' ' + height, role: 'img', 'aria-label': 'VLAN lanes across hosts; each drop lands on the uplink that carries the VLAN' });
      s.setAttribute('class', 'hvmnet-lanes');
      var cols = el('div', { cls: 'hvmnet-hosts', style: { width: width + 'px' } });
      main.appendChild(s);
      main.appendChild(cols);

      lanesShown.forEach(function (l, i) {
        var y = TOP + i * LANE;
        s.appendChild(svg('line', { x1: 0, y1: y, x2: width, y2: y, stroke: l.color, 'stroke-width': 4, opacity: inFilter(l.id) ? 0.9 : 0.25 }));
      });
      hosts.forEach(function (h, hi) {
        var x0 = hi * (COL + GAP);
        var ups = h.uplinks || [];
        var pillX = {};
        ups.forEach(function (u, ui) { pillX[u.name] = x0 + COL * (ui + 0.5) / Math.max(1, ups.length); });
        lanesShown.forEach(function (l, li) {
          var r = (h.rows || []).filter(function (x) { return x.laneId === l.id; })[0];
          if (!r || pillX[r.uplink] == null) return;
          var x = pillX[r.uplink] + (li % 3 - 1) * 6, y = TOP + li * LANE;
          var op = inFilter(l.id) ? 1 : 0.25;
          s.appendChild(svg('line', { x1: x, y1: y, x2: x, y2: height, stroke: l.color, 'stroke-width': 3, opacity: op }));
          s.appendChild(svg('circle', { cx: x, cy: y, r: 7, fill: l.color, opacity: op, stroke: '#fff', 'stroke-width': 2 }));
        });
        cols.appendChild(hostColumn(h, laneById, inFilter, filtering, qm ? vmMatch : null));
      });
    }

    function search(key, label) {
      var i = el('input', { type: 'search', cls: 'hvmnet-search', placeholder: label, 'aria-label': label, id: 'hvmnet-q-' + key + '-' + clusterId });
      i.value = state.q[key];
      i.addEventListener('input', function () {
        state.q[key] = i.value; var pos = i.selectionStart; render();
        var again = document.getElementById(i.id); if (again) { again.focus(); try { again.setSelectionRange(pos, pos); } catch (e) { /* type=search */ } }
      });
      return i;
    }

    function hostColumn(h, laneById, inFilter, filtering, vmMatch) {
      var col = el('div', { cls: 'hvmnet-col' });
      var hitAny = (h.rows || []).some(function (r) { return inFilter(r.laneId); });
      col.appendChild(el('div', { cls: 'hvmnet-pills' }, (h.uplinks || []).map(function (u) {
        var hit = filtering && (h.rows || []).some(function (r) { return r.uplink === u.name && inFilter(r.laneId); });
        return el('span', { cls: 'hvmnet-pill' + (hit ? ' hit' : ''), title: (u.mode || 'Single port') + ': ' + u.ports.join(' + ') + (u.lacp === false ? ' · LACP not negotiated' : '') },
          [sq(u.state, ''), u.name]);
      })));
      var card = el('div', { cls: 'hvmnet-card' + (filtering && !hitAny ? ' hvmnet-faded' : '') });
      var box = el('input', { type: 'checkbox', id: 'hvmnet-pick-' + h.id });
      box.checked = !!state.pick[h.id];
      box.addEventListener('change', function () { state.pick[h.id] = box.checked; render(); });
      card.appendChild(el('div', { cls: 'hvmnet-card-head' + (filtering && !hitAny ? ' dim' : '') }, [serverLink(h.id, h.name), el('label', { 'for': box.id }, [box, 'Compare'])]));
      var tb = el('table', { cls: 'hvmnet-t' });
      tb.appendChild(el('tr', null, [el('th', { text: 'VLAN' }), el('th', { text: 'Host IP' }), el('th', { text: 'Uplink' }), el('th', { cls: 'num', text: 'Link' })]));
      (h.rows || []).forEach(function (r) {
        var l = laneById[r.laneId] || {};
        var fade = filtering && !inFilter(r.laneId);
        var link = r.state === 'unknown' ? 'Not read' : r.up + ' of ' + r.total;
        tb.appendChild(el('tr', { cls: (r.state === 'some' || r.state === 'none' ? 'warn' : '') + (fade ? ' hvmnet-faded' : ''), title: l.label }, [
          el('td', { cls: 'num' }, [el('span', { cls: 'hvmnet-sw', style: { background: l.color || '#ccc' }, 'aria-hidden': 'true' }), laneTitle(r)]),
          el('td', { text: r.hostIp || 'No host IP' }),
          el('td', null, [r.uplink, el('span', { cls: 'ports', text: (r.ports || []).join(' + ') })]),
          el('td', { cls: 'num' }, [sq(r.state, link)]),
        ]));
      });
      (h.missing || []).forEach(function (m) {
        var l = laneById[m.laneId]; if (!l || !l.hosts) return;
        tb.appendChild(el('tr', { cls: 'warn' + (filtering && !inFilter(m.laneId) ? ' hvmnet-faded' : '') }, [
          el('td', { cls: 'num' }, [el('span', { cls: 'hvmnet-sw', style: { background: l.color }, 'aria-hidden': 'true' }), laneTitle(l)]),
          el('td', { colspan: '3', text: 'Not on this host (' + (l.switchName || 'its switch') + ' has no uplink here)' }),
        ]));
      });
      card.appendChild(tb);
      (h.notes || []).forEach(function (n) { card.appendChild(el('div', { cls: 'hvmnet-note' + (n.warn ? ' warn' : ''), text: n.text })); });
      card.appendChild(el('div', { cls: 'hvmnet-foot' }, [profileLine(state.profiles[h.id]), el('br'),
        el('a', { href: '/infrastructure/servers/' + h.id, text: 'Ports and upstream' }), el('span', { cls: 'hvmnet-small', text: ' · ' + readingText(h.reading) })]));
      col.appendChild(card);

      var vms = (h.vms || []).filter(function (v) { return !vmMatch || vmMatch(v); });
      var limit = state.showAll[h.id] ? vms.length : 3;
      vms.slice(0, limit).forEach(function (v) {
        var vHit = !filtering || (v.nics || []).some(function (n) { return inFilter(n.laneId); });
        col.appendChild(el('div', { cls: 'hvmnet-vm' + (vHit ? '' : ' hvmnet-faded') }, [
          el('div', { cls: 'top' }, [serverLink(v.id, v.name), el('span', { cls: 'hvmnet-chip', text: powerText(v.powerState) })]),
        ].concat((v.nics || []).map(function (n) {
          var l = laneById[n.laneId];
          return el('div', { cls: 'nic' + (filtering && !inFilter(n.laneId) ? ' hvmnet-faded' : '') }, [
            el('span', null, [el('span', { cls: 'hvmnet-sw', style: { background: l ? l.color : '#ccc' }, 'aria-hidden': 'true' }), n.name || 'nic']),
            el('span', { text: n.vlanId ? 'VLAN ' + n.vlanId : (n.networkName || 'Untagged') }),
            el('span', { text: n.ip || '' }),
          ]);
        }))));
      });
      if (vms.length > limit) col.appendChild(el('a', { cls: 'hvmnet-link', href: '#', text: 'Show ' + plural(vms.length - limit, 'more VM') + ' on this host',
        on: { click: function (e) { e.preventDefault(); state.showAll[h.id] = true; render(); } } }));
      return col;
    }

    // ---- Compare hosts
    function renderCompare() {
      var ids = Object.keys(state.pick).filter(function (k) { return state.pick[k] && ID.test(k); });
      var top = el('div', { cls: 'hvmnet-head' }, [el('h3', { text: 'Compare hosts' }), el('span', { cls: 'hvmnet-spacer' }), btn('Back to topology', function () { state.mode = 'topology'; render(); })]);
      shell.appendChild(top);
      var body = el('div');
      shell.appendChild(body);
      var key = ids.join(',');
      // Redraws (differences only, show all) reuse the last comparison of the same hosts; Compare selected asks again.
      var ask = state.cmp && state.cmp.key === key ? Promise.resolve(state.cmp.data)
        : (body.appendChild(busy('Comparing…')), get('/compare?clusterId=' + clusterId + '&hostIds=' + key).then(function (c) { state.cmp = { key: key, data: c }; return c; }));
      ask.then(function (c) {
        clear(body);
        top.insertBefore(el('span', { cls: 'hvmnet-chip' + (c.differences ? ' warn' : ''), text: c.differences ? plural(c.differences, 'physical difference') : 'No physical differences' }), top.children[1]);
        var prof = el('div', { cls: 'hvmnet-panel' }, [el('h4', { text: 'Configuration: checked by Host Profiles, not here' })]);
        (c.hosts || []).forEach(function (h) { prof.appendChild(el('div', null, [serverLink(h.id, h.name), ': ', profileLine(state.profiles[h.id])])); });
        prof.appendChild(el('p', { cls: 'hvmnet-small', text: 'Host settings such as packages, NTP and syslog belong to the profile. This page shows its status and does not check them again.' }));
        body.appendChild(prof);
        var diffOnly = !!state.diffOnly;
        var panel = el('div', { cls: 'hvmnet-panel' }, [el('div', { cls: 'hvmnet-head' }, [el('h4', { text: 'On the wire: what a profile cannot see', style: { margin: 0 } }), el('span', { cls: 'hvmnet-spacer' }),
          btn(diffOnly ? 'Show all rows' : 'Differences only', function () { state.diffOnly = !diffOnly; render(); }, 'small')])]);
        var tb = el('table', { cls: 'hvmnet-t' });
        tb.appendChild(el('tr', null, [el('th', { text: 'Item' })].concat((c.hosts || []).map(function (h) { return el('th', { text: h.name }); })).concat([el('th', { text: 'Result' })])));
        (c.rows || []).filter(function (r) { return !diffOnly || !r.match; }).forEach(function (r) {
          tb.appendChild(el('tr', { cls: r.match ? '' : 'warn' }, [el('td', null, [el('b', { text: r.item })])].concat((r.values || []).map(function (v) { return el('td', { text: v }); }))
            .concat([el('td', null, [el('span', { cls: 'hvmnet-res' + (r.match ? '' : ' diff'), text: r.match ? 'Match' : 'Different' })])])));
        });
        panel.appendChild(el('div', { style: { overflowX: 'auto' } }, [tb]));
        panel.appendChild(el('p', { cls: 'hvmnet-small', text: 'Switch port numbers are expected to differ between hosts, so upstream is compared by switch, and cabling as a pattern.' }));
        body.appendChild(panel);
        if ((c.findings || []).length) body.appendChild(el('div', { cls: 'hvmnet-cards' }, c.findings.map(function (f) {
          return el('div', { cls: 'hvmnet-cardbox' }, [el('div', { cls: 'k', text: f.kind }), el('div', { cls: 'v warn', text: f.title }), el('div', { cls: 'd', text: f.text })]);
        })));
      }).catch(function (e) { clear(body); body.appendChild(err('Could not compare: ' + e.message)); });
    }

    render();
    profiles(clusterId).then(function (p) { state.profiles = p; if (state.topo && state.mode === 'topology') render(); });
    load(false).then(function () {
      // Read the hosts once when any reading is missing or older than a minute; the routes reuse recent readings.
      var stale = (state.topo.hosts || []).some(function (h) { return !h.reading || h.reading.state !== 'ok' || h.reading.ageMs > 60000; });
      if (stale) return readHosts(false);
    }).catch(function (e) { state.error = 'Could not read the inventory: ' + e.message; render(); });
  }

  // ---------------------------------------------------------------- host: Host ports

  function hostView(shell, serverId) {
    var data = null, msg = null, poll = null;
    function load() {
      return getReady('/hostPorts?serverId=' + serverId).then(function (d) { data = d; render(); schedule(); })
        .catch(function (e) { clear(shell); shell.appendChild(err('Could not read this host: ' + e.message)); });
    }
    function schedule() {
      if (poll) { clearTimeout(poll); poll = null; }
      var busyNow = (data.ports || []).some(function (p) { return (p.upstream && p.upstream.capture && p.upstream.capture.state === 'running') || (p.blink && p.blink.untilMs > 0); });
      if (busyNow && document.body.contains(shell)) poll = setTimeout(load, 5000);
    }
    function readHost(fresh) {
      clear(shell); shell.appendChild(busy('Reading the host…'));
      return get('/read?serverId=' + serverId + (fresh ? '&fresh=1' : '')).then(function (r) {
        var f = (r.hosts || []).filter(function (h) { return !h.ok; })[0];
        msg = f ? (f.error || 'The reading failed.') : null;
      }).catch(function (e) { msg = e.message; }).then(load);
    }
    function action(kind, port, extra) {
      var params = { serverId: serverId, port: port };
      Object.keys(extra || {}).forEach(function (k) { params[k] = extra[k]; });
      // Show the action at once: the host answers the POST only after it has started the command.
      var row = (data.ports || []).filter(function (x) { return x.name === port; })[0];
      if (row && kind === 'capture') row.upstream = Object.assign({}, row.upstream, { capture: { state: 'running', protocol: params.protocol }, reason: 'Starting the ' + String(params.protocol).toUpperCase() + ' capture…' });
      if (row && kind === 'blink') row.blink = { untilMs: d0blink() };
      render();
      return post('/' + kind, params).then(function () { msg = null; return load(); }).catch(function (e) { msg = e.message; render(); });
    }
    function d0blink() { return ((data && data.blinkSeconds) || 60) * 1000; }
    function render() {
      clear(shell);
      var d = data;
      var h = d.host || {};
      var down = (d.ports || []).filter(function (p) { return p.link === 'down'; }).length;
      shell.appendChild(el('div', { cls: 'hvmnet-head' }, [
        el('h3', { text: h.name }),
        down ? el('span', { cls: 'hvmnet-chip warn', text: plural(down, 'port') + ' down' }) : null,
        d.cluster ? el('span', { cls: 'hvmnet-muted' }, ['in ', el('a', { href: '/infrastructure/clusters/' + d.cluster.id, text: d.cluster.name })]) : null,
        el('span', { cls: 'hvmnet-spacer' }),
        btn('Refresh from host', function () { readHost(true); }),
        d.cluster ? el('a', { cls: 'hvmnet-btn primary', href: '/infrastructure/clusters/' + d.cluster.id, text: 'Open in cluster topology' }) : null,
      ]));
      var r = h.reading || {};
      shell.appendChild(el('p', { cls: 'hvmnet-muted', text: r.state === 'ok' ? 'Read from the host ' + age(r.ageMs) + ' with tools already on it. Nothing is installed on the host or the manager.'
        : r.state === 'error' ? 'The last reading failed: ' + (r.error || '') : 'Not read yet.' }));
      if (msg) shell.appendChild(err(msg));
      var tb = el('table', { cls: 'hvmnet-t hvmnet-ports' });
      tb.appendChild(el('tr', null, ['Port', 'Uplink', 'Link', 'Speed', 'Cable', 'Upstream', 'Find in rack'].map(function (x) { return el('th', { text: x }); })));
      (d.ports || []).forEach(function (p) {
        var u = p.uplink || {}, c = p.cable || {}, up = p.upstream || {};
        var warn = p.link === 'down' || u.warn;
        var role = [u.mode, u.role].filter(Boolean).join(' · ');
        var upCell;
        if (up.heard && up.peerHost) upCell = [el('b', { text: 'No switch heard' }), el('span', { cls: 'sub', text: 'Hears the server ' + up.switch + ', not a switch: the switch on this port sends no LLDP or CDP.' })];
        else if (up.heard && up.stale) upCell = [el('b', { text: up.switch + (up.port ? ' · ' + up.port : '') }), el('span', { cls: 'sub warn', text: 'Last heard before the link went down (' + up.source + ')' })];
        else if (up.heard) upCell = [el('b', { text: up.switch + (up.port ? ' · ' + up.port : '') }), el('span', { cls: 'sub', text: up.source + (/capture$/.test(up.source || '') ? (up.capture && up.capture.ageMs != null ? ' · ' + age(up.capture.ageMs) : '') : r.state === 'ok' ? ' · ' + age(r.ageMs) : '') + (up.more ? ' · ' + plural(up.more, 'other neighbor') : '') })];
        else upCell = [el('b', { text: up.capture && up.capture.state === 'running' ? 'Listening…' : 'Nothing heard' }), el('span', { cls: 'sub' + (p.link === 'down' ? ' warn' : ''), text: up.reason || '' })];
        if (up.heard && up.portDescription && up.portDescription !== up.port) upCell.push(el('span', { cls: 'sub', text: up.portDescription }));
        var acts = el('div', { cls: 'act' });
        if (d.canOperate) {
          var blinking = p.blink && p.blink.untilMs > 0;
          acts.appendChild(btn(blinking ? 'Blinking (' + Math.ceil(p.blink.untilMs / 1000) + ' s)' : 'Blink light', function () { action('blink', p.name); }, 'small', 'Flash this port\'s LED for ' + d.blinkSeconds + ' s'));
          if (blinking) acts.lastChild.disabled = true;
          if (!up.heard && up.canCapture && !(up.capture && up.capture.state === 'running')) {
            acts.appendChild(btn('Listen for LLDP', function () { action('capture', p.name, { protocol: 'lldp' }); }, 'small', 'Capture for up to 35 s'));
            acts.appendChild(btn('Listen for CDP', function () { action('capture', p.name, { protocol: 'cdp' }); }, 'small', 'Capture for up to 65 s'));
          }
          if (p.blink && p.blink.error) acts.appendChild(el('span', { cls: 'sub warn', text: p.blink.error }));
        } else acts.appendChild(el('span', { cls: 'hvmnet-small', text: 'Needs Operate' }));
        tb.appendChild(el('tr', { cls: warn ? 'warn' : '' }, [
          el('td', null, [el('b', { text: p.name })]),
          el('td', null, [el('b', { text: u.switchName || (u.bond || 'Not in a virtual switch') }), role ? el('span', { cls: 'sub' + (u.warn ? ' warn' : ''), text: role }) : null]),
          el('td', { cls: 'num' }, [sq(p.link === 'up' ? 'up' : (p.link === 'down' ? 'none' : 'unknown'), p.link === 'up' ? 'Up' : (p.link === 'down' ? 'Down' : 'Unknown'))]),
          el('td', { cls: 'num', text: p.link === 'down' ? 'No link' : speed(p.speedMbps) }),
          el('td', null, [el('b', { text: c.label || '' }), c.detail ? el('span', { cls: 'sub' + (c.warn ? ' warn' : ''), text: c.detail }) : null]),
          el('td', null, upCell),
          el('td', null, [acts]),
        ]));
      });
      shell.appendChild(el('div', { cls: 'hvmnet-panel', style: { overflowX: 'auto', padding: '4px 8px' } }, [tb]));
      shell.appendChild(el('p', { cls: 'hvmnet-small', text: 'Upstream names the switch and port and how it was heard (LLDP daemon, network listener, or a capture you start). When nothing is heard it says why. Blink light flashes the port\'s own LED for ' + d.blinkSeconds + ' seconds, then stops by itself. Blink and captures need the Operate permission; viewing needs only Read.' }));
      var prof = el('div', { cls: 'hvmnet-cardbox' }, [el('div', { cls: 'k', text: 'Host profile' }), el('div', { cls: 'v', text: '…' })]);
      shell.appendChild(el('div', { cls: 'hvmnet-cards' }, [
        el('div', { cls: 'hvmnet-cardbox' }, [el('div', { cls: 'k', text: 'Cabling pattern' }), el('div', { cls: 'v' + (/only/.test(d.pattern || '') ? ' warn' : ''), text: d.pattern || '' }),
          el('div', { cls: 'd', text: (d.notes || []).map(function (n) { return n.text; }).join(' ') })]),
        prof,
        el('div', { cls: 'hvmnet-cardbox' }, [el('div', { cls: 'k', text: 'Outside HVM' }), el('div', { cls: 'v', text: 'Corporate network' }), el('div', { cls: 'd', text: 'Switch names and ports are shown as reported by the switches. Nothing beyond them is drawn.' })]),
      ]));
      if (d.cluster) profiles(d.cluster.id).then(function (ps) {
        var p = ps[h.id];
        prof.lastChild.textContent = p ? p.name + ': ' + (p.compliant ? 'compliant' : (p.bad ? plural(p.bad, 'item') + ' out of compliance' : p.status)) : 'No Host Profile status';
        if (p && !p.compliant) prof.lastChild.className = 'v warn';
        prof.appendChild(el('div', { cls: 'd', text: 'Configuration is checked by Host Profiles. This tab shows only what is observed on the ports.' }));
      });
    }
    shell.textContent = '';
    shell.appendChild(busy('Loading…'));
    load().then(function () {
      var r = data && data.host && data.host.reading;
      if (!r || r.state !== 'ok' || r.ageMs > 60000) return readHost(false);
    });
  }

  // ---------------------------------------------------------------- vm: VM path

  function vmView(shell, serverId) {
    function load() {
      return getReady('/vmPath?serverId=' + serverId).then(function (d) {
        if (d.notHvm) { clear(shell); shell.appendChild(el('p', { cls: 'hvmnet-muted', text: 'This VM does not run on an HVM host.' })); return d; }
        render(d); return d;
      }).catch(function (e) { clear(shell); shell.appendChild(err('Could not read this VM\'s network: ' + e.message)); });
    }
    function render(d) {
      clear(shell);
      var host = d.host || {};
      shell.appendChild(el('div', { cls: 'hvmnet-head' }, [
        el('h3', { text: d.vm.name }),
        host.id ? el('span', { cls: 'hvmnet-muted' }, ['on ', serverLink(host.id, host.name)]) : null,
        el('span', { cls: 'hvmnet-spacer' }),
        el('span', { cls: 'hvmnet-small', text: readingText(host.reading) }),
        d.cluster ? el('a', { cls: 'hvmnet-btn primary', href: '/infrastructure/clusters/' + d.cluster.id, text: 'Open in cluster topology' }) : null,
      ]));
      shell.appendChild(el('p', { cls: 'hvmnet-muted', text: 'This VM\'s slice of the cluster network: each step is one hop toward the physical ports.' }));
      var flow = el('div', { cls: 'hvmnet-flow' }, ['Virtual machine', 'Virtual NICs', 'VLANs', 'Host uplink', 'Physical ports'].map(function (x) { return el('div', { cls: 'h', text: x }); }));
      var nics = d.nics || [];
      if (!nics.length) flow.appendChild(el('div', { style: { gridColumn: '1 / -1' }, cls: 'hvmnet-muted', text: 'Morpheus lists no network interfaces for this VM.' }));
      nics.forEach(function (n, i) {
        var u = n.uplink;
        flow.appendChild(i === 0 ? el('div', { cls: 'hvmnet-node', style: { gridRow: '2 / span ' + nics.length } }, [el('b', { text: d.vm.name }), el('span', { cls: 'sub', text: powerText(d.vm.powerState) + (host.name ? ' on ' + host.name : '') })]) : el('span', { style: { display: 'none' } }));
        flow.appendChild(el('div', { cls: 'hvmnet-node' }, [el('b', { text: n.name || 'nic' }), el('span', { cls: 'sub', text: n.ip || 'No IP in Morpheus' })]));
        flow.appendChild(el('div', { cls: 'hvmnet-node vlan', style: { borderColor: n.notOnHost ? '#c2410c' : '#0f7b6c' } }, [el('b', { text: n.vlanId ? 'VLAN ' + n.vlanId : 'Untagged' }), el('span', { cls: 'sub', text: n.networkName || '' })]));
        flow.appendChild(el('div', { cls: 'hvmnet-node' }, u ? [el('b', { text: u.name }), el('span', { cls: 'sub', text: [u.mode, u.total > 1 ? 'tagged trunk' : null].filter(Boolean).join(', ') }), el('span', { cls: 'sub', text: u.state === 'unknown' ? 'Not read yet' : u.up + ' of ' + u.total + ' ports up' + (u.lacp === false ? ', LACP not negotiated' : '') })]
          : [el('b', { text: n.notOnHost ? 'Not on this host' : 'Unknown' }), el('span', { cls: 'sub', text: n.notOnHost ? 'The host has no uplink on this VLAN\'s switch' : 'No virtual switch carries this network' })]));
        flow.appendChild(el('div', { cls: 'hvmnet-node last' }, (n.ports || []).length ? n.ports.map(function (p) {
          return el('div', null, [el('b', { text: p.name + ' ' }), sq(p.link === 'up' ? 'up' : (p.link === 'down' ? 'none' : 'unknown'), (p.link === 'up' ? 'Up' : p.link === 'down' ? 'Down' : 'Not read') + (p.speed ? ', ' + p.speed : '')),
            p.upstream ? el('span', { cls: 'sub', text: 'to ' + p.upstream }) : null]);
        }) : [el('span', { cls: 'hvmnet-muted', text: '—' })]));
      });
      shell.appendChild(el('div', { cls: 'hvmnet-panel', style: { overflowX: 'auto' } }, [flow]));
      var red = (d.redundancy || [])[0];
      shell.appendChild(el('div', { cls: 'hvmnet-cards' }, [
        el('div', { cls: 'hvmnet-cardbox' }, [el('div', { cls: 'k', text: 'Can run on' }), el('div', { cls: 'v', text: (d.canRunOn || []).map(function (h) { return h.name; }).join(', ') || 'No host' }),
          el('div', { cls: 'd', text: d.needsLanes ? 'Only these hosts carry all of this VM\'s VLANs.' : 'This VM has no VLAN the plugin can place.' })]),
        el('div', { cls: 'hvmnet-cardbox' }, [el('div', { cls: 'k', text: 'Cannot run on' }), el('div', { cls: 'v' + ((d.cannotRunOn || []).length ? ' warn' : ''), text: (d.cannotRunOn || []).map(function (h) { return h.name; }).join(', ') || 'None' }),
          el('div', { cls: 'd', text: (d.cannotRunOn || []).map(function (h) { return h.name + ': ' + h.missing.join(', '); }).join('. ') })]),
        el('div', { cls: 'hvmnet-cardbox' }, [el('div', { cls: 'k', text: 'Uplink redundancy' }), el('div', { cls: 'v' + (red && red.state === 'some' ? ' warn' : ''), text: red ? (red.state === 'unknown' ? 'Not read yet' : red.up + ' of ' + red.total + ' ports up') : 'No uplink' }),
          el('div', { cls: 'd', text: red ? red.name + (host.name ? ' on ' + host.name : '') + (red.switches.length > 1 ? ', split across ' + red.switches.join(' and ') : red.switches.length === 1 ? ', on ' + red.switches[0] + ' only' : '') : '' })]),
      ]));
    }
    shell.textContent = '';
    shell.appendChild(busy('Loading…'));
    load().then(function (d) {
      var r = d && d.host && d.host.reading;
      if (d && d.host && (!r || r.state !== 'ok' || r.ageMs > 60000)) {
        return get('/read?serverId=' + d.host.id).catch(function () { return null; }).then(load);
      }
    });
  }

  // ---------------------------------------------------------------- wiring

  function fill(shell) {
    var view = shell.getAttribute('data-hvmnet-view');
    var id = shell.getAttribute('data-hvmnet-id');
    if (!ID.test(id || '')) { shell.textContent = 'HVM Network Topology: no id.'; return; }
    if (view === 'cluster') clusterView(shell, id);
    else if (view === 'host') hostView(shell, id);
    else if (view === 'vm') vmView(shell, id);
  }

  /** A shell is filled only on the page it belongs to: its cluster's or server's own detail page. */
  function onItsPage(s) {
    var view = s.getAttribute('data-hvmnet-view');
    var p = window.location.pathname;
    var m = view === 'cluster' ? /^\/infrastructure\/clusters\/(\d{1,18})(?:[\/?#]|$)/.exec(p)
      : /^\/infrastructure\/(?:servers|hosts|vms|compute\/servers)\/(\d{1,18})(?:[\/?#]|$)/.exec(p);
    return !!m && m[1] === s.getAttribute('data-hvmnet-id') && ['cluster', 'host', 'vm'].indexOf(view) >= 0;
  }

  function scan() {
    var shells = document.querySelectorAll('.hvmnet-shell:not([data-hvmnet-done])');
    Array.prototype.forEach.call(shells, function (s) {
      if (!onItsPage(s)) return;
      s.setAttribute('data-hvmnet-done', '1');
      try { fill(s); } catch (e) { s.textContent = 'HVM Network Topology: ' + e.message; }
    });
  }

  var queued = false;
  function soon() {
    if (queued) return;
    queued = true;
    setTimeout(function () { queued = false; scan(); }, 50);
  }
  if (document.readyState === 'loading') document.addEventListener('DOMContentLoaded', soon); else soon();
  new MutationObserver(soon).observe(document.documentElement, { childList: true, subtree: true });
})();
