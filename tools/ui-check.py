"""Opens the plugin's tabs on a Morpheus appliance in headless Chromium: the cluster's Network topology (then Compare
hosts), an HVM host's Host ports (and tries Blink light and a CDP capture), and a VM's VM path. Prints each tab's text,
HTTP errors and console errors, and saves screenshots. Run in the Playwright image (see tools/ui-check.sh).

Env: MORPHEUS_URL, MORPHEUS_USER, MORPHEUS_PASSWORD, CLUSTER_ID, HOST_ID, VM_ID, OUT (screenshot directory),
TAB (tab name), ACTIONS=1 to also blink and capture on the host.
"""
import os, sys, time
from playwright.sync_api import sync_playwright

url = os.environ['MORPHEUS_URL'].rstrip('/')
out = os.environ.get('OUT', '/out')
tab = os.environ.get('TAB', 'Network topology')
cluster = os.environ['CLUSTER_ID']
host = os.environ.get('HOST_ID')
vm = os.environ.get('VM_ID')
actions = os.environ.get('ACTIONS') == '1'
failed = []


def open_tab(pg, path):
    pg.goto(url + path)
    try:
        pg.wait_for_load_state('networkidle', timeout=60000)
    except Exception:
        pass  # Morpheus pages may keep polling; the tab link is what matters.
    t = pg.get_by_role('link', name=tab, exact=True)
    if t.count() == 0:
        t = pg.locator(f'a:has-text("{tab}")')
    if t.count() == 0:
        return False
    # Morpheus may put extra tabs in an overflow menu: click the first visible link, else click it from script.
    vis = [i for i in range(t.count()) if t.nth(i).is_visible()]
    if vis:
        t.nth(vis[0]).click()
    else:
        t.first.evaluate('e => e.click()')
    return True


def settle(pg, done, seconds=120):
    """Waits until the shell's text passes done(text), or the time runs out."""
    deadline = time.time() + seconds
    txt = ''
    while time.time() < deadline:
        sh = pg.locator('.hvmnet-shell[data-hvmnet-done]')
        txt = sh.first.inner_text() if sh.count() else ''
        if txt and done(txt):
            return txt
        time.sleep(1)
    return txt


def shot(pg, name):
    sh = pg.locator('.hvmnet-shell')
    if sh.count():
        sh.first.screenshot(path=f'{out}/{name}.png')
    else:
        pg.screenshot(path=f'{out}/{name}.png', full_page=True)


def report(name, txt):
    print(f'\n===== {name} =====')
    print(txt[:6000] if txt else 'NO SHELL TEXT')


with sync_playwright() as p:
    b = p.chromium.launch()
    ctx = b.new_context(ignore_https_errors=True, viewport={'width': 1600, 'height': 1200})
    pg = ctx.new_page()
    console = []
    pg.on('console', lambda m: console.append(f'{m.type}: {m.text}'))
    bad = []
    pg.on('response', lambda r: bad.append(f'{r.status} {r.request.method} {r.url}') if r.status >= 400 else None)
    pg.goto(url + '/login/auth')
    pg.fill('input[name="username"]', os.environ['MORPHEUS_USER'])
    pg.fill('input[name="password"]', os.environ['MORPHEUS_PASSWORD'])
    pg.locator('button[type="submit"], input[type="submit"]').first.click()
    pg.wait_for_load_state('networkidle')

    # Cluster: Network topology, then Compare hosts.
    if not open_tab(pg, f'/infrastructure/clusters/{cluster}'):
        failed.append('cluster tab missing')
    else:
        t0 = time.time()
        txt = settle(pg, lambda s: 'Reading' not in s and 'Ports and upstream' in s)
        print(f'cluster tab settled in {time.time() - t0:.1f} s')
        report('Network topology', txt)
        shot(pg, 'cluster-topology')
        boxes = pg.locator('.hvmnet-card-head input[type="checkbox"]')
        if boxes.count() >= 2:
            boxes.nth(0).check(); boxes.nth(1).check()
            pg.get_by_role('button', name='Compare selected (2)').click()
            txt = settle(pg, lambda s: 'Comparing' not in s and 'result' in s.lower(), 60)
            report('Compare hosts', txt)
            shot(pg, 'cluster-compare')
            pg.get_by_role('button', name='Back to topology').click()
            # VLAN filter: pick the first VLAN button and screenshot the faded view.
            v = pg.locator('.hvmnet-vlan')
            if v.count() > 4:
                v.nth(4).click(); time.sleep(1)
                shot(pg, 'cluster-filter')
        else:
            failed.append('fewer than 2 hosts to compare')

    # Host: Host ports.
    if host:
        if not open_tab(pg, f'/infrastructure/servers/{host}'):
            failed.append('host tab missing')
        else:
            txt = settle(pg, lambda s: 'Loading' not in s and 'Reading the host' not in s and 'Find in rack' in s)
            report('Host ports', txt)
            shot(pg, 'host-ports')
            if actions:
                row = pg.locator('.hvmnet-ports tr', has_text='ens39')
                row.get_by_role('button', name='Blink light').click()
                time.sleep(12)
                print('\nens39 after Blink light:', pg.locator('.hvmnet-ports tr', has_text='ens39').inner_text())
                # A CDP capture from the page's own script path (same headers and CSRF as the buttons).
                res = pg.evaluate('''() => {
                    const m = document.querySelector('meta[name="_csrf"]');
                    const h = document.querySelector('meta[name="_csrf_header"]');
                    const headers = {'Accept': 'application/json', 'X-Requested-With': 'XMLHttpRequest',
                                     'Content-Type': 'application/x-www-form-urlencoded'};
                    if (m) headers[(h && h.content) || 'X-XSRF-TOKEN'] = m.content;
                    return fetch('/plugin/hvmNetwork/capture', {method: 'POST', credentials: 'same-origin', headers,
                        body: 'serverId=%s&port=ens40&protocol=cdp'}).then(r => r.status + ' ' + (r.redirected ? 'redirected ' : '') + r.url).catch(e => 'ERR ' + e)
                }''' % int(host))
                print('capture POST:', res)
                time.sleep(75)
                st = pg.evaluate('''() => fetch('/plugin/hvmNetwork/hostPorts?serverId=%s', {credentials: 'same-origin',
                    headers: {'Accept': 'application/json', 'X-Requested-With': 'XMLHttpRequest'}}).then(r => r.json())
                    .then(j => JSON.stringify((j.ports || []).filter(p => p.name === 'ens40' || p.name === 'ens39').map(p => ({n: p.name, up: p.upstream, blink: p.blink}))) || JSON.stringify(j))''' % int(host))
                print('after actions:', st)
                shot(pg, 'host-ports-after-actions')

    # VM: VM path.
    if vm:
        if not open_tab(pg, f'/infrastructure/servers/{vm}'):
            failed.append('VM tab missing')
        else:
            txt = settle(pg, lambda s: 'Loading' not in s and 'Can run on' in s, 90)
            report('VM path', txt)
            shot(pg, 'vm-path')

    print('\nHTTP errors:', '\n'.join(bad) or 'none')
    errs = [c for c in console if c.startswith('error')]
    print('console errors:', len(errs)); print('\n'.join(errs[:10]))
    print('failed checks:', failed or 'none')
    b.close()
    sys.exit(1 if failed else 0)
