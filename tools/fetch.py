"""Signs in to a Morpheus appliance in headless Chromium and fetches same-origin URLs with the browser session (plugin
routes accept no API token). Prints nothing secret; writes each response body to OUT_DIR/<n>.json.
Run in the Playwright image (see tools/fetch.sh). Env: MORPHEUS_URL, MORPHEUS_USER, MORPHEUS_PASSWORD, PATHS (one per
line, e.g. /plugin/hvmNetwork/inventory?clusterId=2), METHOD (GET or POST, default GET), OUT_DIR.
"""
import json, os
from playwright.sync_api import sync_playwright

url = os.environ['MORPHEUS_URL'].rstrip('/')
paths = [p for p in os.environ['PATHS'].splitlines() if p.strip()]
method = os.environ.get('METHOD', 'GET')
out = os.environ.get('OUT_DIR', '/out')
with sync_playwright() as p:
    b = p.chromium.launch()
    ctx = b.new_context(ignore_https_errors=True)
    pg = ctx.new_page()
    pg.goto(url + '/login/auth')
    pg.fill('input[name="username"]', os.environ['MORPHEUS_USER'])
    pg.fill('input[name="password"]', os.environ['MORPHEUS_PASSWORD'])
    pg.locator('button[type="submit"], input[type="submit"]').first.click()
    pg.wait_for_load_state('networkidle')
    pg.goto(url + '/infrastructure/clusters')
    for i, path in enumerate(paths):
        r = pg.evaluate('''([path, method]) => fetch(path, {method, credentials: 'same-origin',
            headers: {'X-Requested-With': 'XMLHttpRequest', 'Accept': 'application/json'}}).then(async r => [r.status, await r.text()])''', [path.strip(), method])
        name = f'{out}/{i}.json'
        open(name, 'w').write(r[1])
        print(r[0], path.strip(), '->', name, len(r[1]), 'bytes')
