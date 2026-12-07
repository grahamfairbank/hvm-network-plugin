package io.github.grahamfairbank.hvmnetwork

import com.morpheusdata.core.MorpheusContext
import com.morpheusdata.core.Plugin
import com.morpheusdata.model.Account
import com.morpheusdata.model.ComputeServer
import com.morpheusdata.model.ComputeServerGroup
import com.morpheusdata.model.Permission
import com.morpheusdata.views.JsonResponse
import com.morpheusdata.views.ViewModel
import com.morpheusdata.web.PluginController
import com.morpheusdata.web.Route
import groovy.util.logging.Slf4j
import io.github.grahamfairbank.hvmnetwork.host.HostReader
import io.github.grahamfairbank.hvmnetwork.model.Compare
import io.github.grahamfairbank.hvmnetwork.model.Ports
import io.github.grahamfairbank.hvmnetwork.model.Topology
import io.github.grahamfairbank.hvmnetwork.model.VmPath
import io.github.grahamfairbank.hvmnetwork.parse.HostSnapshot

/**
 * Plugin routes (v0.1). The tabs render a shell; hvm-network.js fills it from these.
 *
 * <pre>
 *   GET  /plugin/hvmNetwork/status                            ok and the plugin version (Read)
 *   GET  /plugin/hvmNetwork/topology?clusterId=[&fresh=1]     Network topology screen (Read)
 *   GET  /plugin/hvmNetwork/compare?clusterId=&hostIds=1,2    Compare hosts (Read)
 *   GET  /plugin/hvmNetwork/hostPorts?serverId=               Host ports (Read)
 *   GET  /plugin/hvmNetwork/vmPath?serverId=                  VM path (Read)
 *   GET  /plugin/hvmNetwork/read?clusterId=|serverId=[&fresh=1]  reads the hosts (Read; the plugin script only)
 *   POST /plugin/hvmNetwork/capture  serverId, port, protocol  starts an LLDP or CDP capture (Operate)
 *   POST /plugin/hvmNetwork/blink    serverId, port            blinks a port's light for 60 s (Operate)
 *   GET  /plugin/hvmNetwork/inventory?clusterId=              the raw inventory (Read)
 * </pre>
 *
 * The Dispatcher only checks that a role has the permission code at all (even at "none"), so every route checks the
 * level itself, then the tenant. The screens are built from cached readings only; a host command runs only for the
 * plugin script's own request ({@link #scriptRequest}), and actions only for its POST ({@link #postCheck}), so a link
 * or a cross-site page cannot make the plugin run commands.
 */
@Slf4j
class HvmNetworkController implements PluginController {

	static final String BASE = '/hvmNetwork/'
	static final String NEED_READ = 'Your role needs "HVM Network Topology: Read".'
	static final String NEED_OPERATE = 'Your role needs "HVM Network Topology: Operate".'
	static final String JSON_TYPE = 'application/json; charset=utf-8'
	static final long INVENTORY_WAIT_MS = 45_000L
	static final int MAX_COMPARE = 6

	HvmNetworkPlugin plugin
	MorpheusContext morpheus

	HvmNetworkController(HvmNetworkPlugin plugin, MorpheusContext morpheus) {
		this.plugin = plugin
		this.morpheus = morpheus
	}

	@Override String getCode() { 'hvm-network-controller' }
	@Override String getName() { 'HVM Network Topology routes' }
	@Override Plugin getPlugin() { plugin }
	@Override MorpheusContext getMorpheus() { morpheus }

	// Statically compiled: dynamic Permission/Route resolution has thrown MissingPropertyException inside Morpheus for
	// other plugins. Every route needs a permission: Morpheus 9.0.1 never matches one without (404).
	@groovy.transform.CompileStatic
	@Override
	List<Route> getRoutes() {
		List<Permission.AccessType> read = Collections.singletonList(Permission.AccessType.read)
		List<Permission.AccessType> full = Collections.singletonList(Permission.AccessType.full)
		List<Route> routes = new ArrayList<Route>()
		for (String m : ['status', 'topology', 'compare', 'hostPorts', 'vmPath', 'read', 'inventory']) {
			routes.add(Route.build(BASE + m, m, Permission.build(HvmNetworkPlugin.READ_PERMISSION, read)))
		}
		for (String m : ['capture', 'blink']) {
			routes.add(Route.build(BASE + m, m, Permission.build(HvmNetworkPlugin.OPERATE_PERMISSION, full)))
		}
		return routes
	}

	JsonResponse status(ViewModel<Map> model) {
		if (!HvmNetworkPlugin.canRead(model?.user)) return json(model, 403, [ok: false, error: NEED_READ])
		return json(model, 200, [ok: true, version: plugin?.version, canOperate: HvmNetworkPlugin.canOperate(model?.user)])
	}

	JsonResponse inventory(ViewModel<Map> model) {
		return guarded(model, 'inventory') {
			Map c = clusterFor(model)
			if (c.error) return json(model, c.status as int, [ok: false, error: c.error])
			Map inv = inventoryOf(c.cluster as ComputeServerGroup, c.account as Account, fresh(model))
			if (inv.pending) return json(model, 200, inv)
			return json(model, 200, [ok: true] + inv + [ageMs: age(inv)])
		}
	}

	/** Network topology: inventory (cached) plus the hosts' cached readings. Runs no host command. */
	JsonResponse topology(ViewModel<Map> model) {
		return guarded(model, 'topology') {
			Map c = clusterFor(model)
			if (c.error) return json(model, c.status as int, [ok: false, error: c.error])
			ComputeServerGroup cluster = c.cluster as ComputeServerGroup
			Map inv = inventoryOf(cluster, c.account as Account, fresh(model))
			if (inv.pending) return json(model, 200, inv)
			Map topo = Topology.build(inv, readings(inv), now())
			return json(model, 200, [ok: true, inventoryAgeMs: age(inv), canOperate: HvmNetworkPlugin.canOperate(model?.user)] + topo)
		}
	}

	JsonResponse compare(ViewModel<Map> model) {
		return guarded(model, 'compare') {
			Map c = clusterFor(model)
			if (c.error) return json(model, c.status as int, [ok: false, error: c.error])
			List<Long> ids = (param(model, 'hostIds') ?: '').split(',').collect { it.trim() }.findAll { it ==~ /\d{1,18}/ }.collect { it as Long }.unique()
			if (ids.size() < 2 || ids.size() > MAX_COMPARE) return json(model, 400, [ok: false, error: "Choose 2 to ${MAX_COMPARE} hosts to compare.".toString()])
			Map inv = inventoryOf(c.cluster as ComputeServerGroup, c.account as Account, false)
			if (inv.pending) return json(model, 200, inv)
			Map<Long, Map> r = readings(inv)
			Map topo = Topology.build(inv, r, now())
			Map<Long, List<Map>> ports = portsByHost(inv, r, ids)
			if (ids.any { Long id -> !(topo.hosts as List<Map>).any { it.id == id } }) return json(model, 404, [ok: false, error: 'Host not found in this cluster.'])
			return json(model, 200, [ok: true, cluster: topo.cluster] + Compare.build(topo, ports, ids))
		}
	}

	JsonResponse hostPorts(ViewModel<Map> model) {
		return guarded(model, 'hostPorts') {
			Map s = hostFor(model)
			if (s.error) return json(model, s.status as int, [ok: false, error: s.error])
			ComputeServer host = s.server as ComputeServer
			Map inv = inventoryOf(s.cluster as ComputeServerGroup, s.account as Account, false)
			if (inv.pending) return json(model, 200, inv)
			Map<Long, Map> r = readings(inv)
			Map topo = Topology.build(inv, r, now())
			Map th = (topo.hosts as List<Map>).find { it.id == host.id }
			if (th == null) return json(model, 404, [ok: false, error: 'Host not found in its cluster.'])
			Map ih = (inv.hosts as List<Map>).find { it.id == host.id }
			HostReader reader = plugin.hostReader(morpheus)
			List<Map> rows = Ports.markPeers(Ports.rows(host.id, ih, inv.virtualSwitches as List<Map>, r[host.id]?.snapshot as HostSnapshot,
				reader.capturesFor(host.id), reader.blinksFor(host.id), now()), (inv.hosts as List<Map>).collect { it.name as String })
			HostSnapshot snap = r[host.id]?.snapshot as HostSnapshot
			Map out = [ok: true, cluster: topo.cluster, host: [id: host.id, name: th.name, reading: th.reading],
			           ports: rows, uplinks: th.uplinks, notes: th.notes, pattern: Compare.patternSentence(th.uplinks as List<Map>),
			           lldpd: snap ? [state: snap.lldpdState, installed: snap.lldpdInstalled] : null,
			           canOperate: HvmNetworkPlugin.canOperate(model?.user), blinkSeconds: HostReader.BLINK_SECONDS]
			return json(model, 200, out)
		}
	}

	JsonResponse vmPath(ViewModel<Map> model) {
		return guarded(model, 'vmPath') {
			if (!HvmNetworkPlugin.canRead(model?.user)) return json(model, 403, [ok: false, error: NEED_READ])
			Long id = idParam(model, 'serverId')
			if (id == null) return json(model, 400, [ok: false, error: 'Missing or invalid serverId.'])
			Account account = Safe.get { model.user?.account } as Account
			Inventory iv = new Inventory(morpheus)
			ComputeServer vm = iv.server(id, account)
			if (vm == null) return json(model, 404, [ok: false, error: 'VM not found.'])
			Long hostId = Safe.id { vm.parentServer?.id }
			ComputeServer host = hostId != null ? iv.server(hostId, account) : null
			if (host == null || !HvmScope.isHvmHost(host)) return json(model, 200, [ok: true, notHvm: true])
			ComputeServerGroup cluster = iv.clusterOf(host, account)
			if (cluster == null) return json(model, 404, [ok: false, error: 'Cluster not found.'])
			Map inv = inventoryOf(cluster, account, false)
			if (inv.pending) return json(model, 200, inv)
			Map v = (inv.vms as List<Map>).find { it.id == id }
			if (v == null) return json(model, 404, [ok: false, error: 'This VM is not in the cluster inventory yet. Try again in a minute.'])
			Map<Long, Map> r = readings(inv)
			Map topo = Topology.build(inv, r, now())
			List<Map> hp = portsByHost(inv, r, [hostId])[hostId]
			return json(model, 200, [ok: true, cluster: topo.cluster] + VmPath.build(topo, v, hp))
		}
	}

	/** Reads the cluster's hosts (or one host) through the Morpheus agent. The plugin script's own request only. */
	JsonResponse read(ViewModel<Map> model) {
		return guarded(model, 'read') {
			if (!HvmNetworkPlugin.canRead(model?.user)) return json(model, 403, [ok: false, error: NEED_READ])
			if (!scriptRequest(model)) return json(model, 403, [ok: false, error: 'Host readings start from the plugin page only.'])
			List<ComputeServer> hosts
			String where
			if (param(model, 'serverId') != null) {
				Map s = hostFor(model)
				if (s.error) return json(model, s.status as int, [ok: false, error: s.error])
				hosts = [s.server as ComputeServer]
				where = "host ${(s.server as ComputeServer).id}"
			} else {
				Map c = clusterFor(model)
				if (c.error) return json(model, c.status as int, [ok: false, error: c.error])
				hosts = new Inventory(morpheus).hosts(c.cluster as ComputeServerGroup, c.account as Account)
				where = "cluster ${(c.cluster as ComputeServerGroup).id}"
			}
			List<Map> results = plugin.hostReader(morpheus).read(hosts, fresh(model))
			log.info("hvm-network: host reading on ${where} by user ${Safe.id { model.user?.id }}: ${results.size()} hosts, ${results.count { it.ok }} answered")
			return json(model, 200, [ok: true, hosts: results])
		}
	}

	JsonResponse capture(ViewModel<Map> model) {
		return guarded(model, 'capture') {
			Map a = actionFor(model)
			if (a.error) return json(model, a.status as int, [ok: false, error: a.error])
			String protocol = param(model, 'protocol')
			Map r = plugin.hostReader(morpheus).startCapture(a.server as ComputeServer, a.port as String, protocol, a.user as String)
			return json(model, r.ok ? 200 : 409, r)
		}
	}

	JsonResponse blink(ViewModel<Map> model) {
		return guarded(model, 'blink') {
			Map a = actionFor(model)
			if (a.error) return json(model, a.status as int, [ok: false, error: a.error])
			Map r = plugin.hostReader(morpheus).startBlink(a.server as ComputeServer, a.port as String, a.user as String)
			if (r.until) r.untilMs = Math.max(0L, (r.until as Long) - now())
			r.remove('until')
			return json(model, r.ok ? 200 : 409, r)
		}
	}

	/** Operate, POST from the plugin script, a visible HVM host, and a port name. */
	Map actionFor(ViewModel<Map> model) {
		if (!HvmNetworkPlugin.canOperate(model?.user)) return [status: 403, error: NEED_OPERATE]
		Map refused = postCheck(model)
		if (refused) return [status: 403, error: refused.error]
		Map s = hostFor(model)
		if (s.error) return s
		String port = param(model, 'port')
		if (!io.github.grahamfairbank.hvmnetwork.host.HostCommands.validName(port)) return [status: 400, error: 'Not a valid port name.']
		return [server: s.server, port: port, user: Safe.str { model.user?.username } ?: Safe.str { model.user?.id }]
	}

	// ---------------------------------------------------------------------------------------------------------------

	Map inventoryOf(ComputeServerGroup cluster, Account account, boolean fresh) {
		boolean master = Tenancy.isMaster(account)
		String key = InventoryCache.key(cluster.id, master, Safe.id { account?.id })
		try {
			return plugin.inventoryCache().get(key, fresh, INVENTORY_WAIT_MS) { -> new Inventory(morpheus).read(cluster, account) }
		} catch (java.util.concurrent.TimeoutException e) {
			return [ok: false, pending: true, error: 'Still reading the inventory. This page will try again.']
		}
	}

	/** Cached host readings for the inventory's hosts (no command). */
	Map<Long, Map> readings(Map inv) {
		Map<Long, Map> out = [:]
		HostReader reader = plugin.hostReader(morpheus)
		(inv.hosts as List<Map>).each { Map h -> Map r = reader.snapshots.get(h.id as Long); if (r) out[h.id as Long] = r }
		return out
	}

	Map<Long, List<Map>> portsByHost(Map inv, Map<Long, Map> r, List<Long> ids) {
		HostReader reader = plugin.hostReader(morpheus)
		Map<Long, List<Map>> out = [:]
		ids.each { Long id ->
			Map ih = (inv.hosts as List<Map>).find { it.id == id }
			if (ih) out[id] = Ports.markPeers(Ports.rows(id, ih, inv.virtualSwitches as List<Map>, r[id]?.snapshot as HostSnapshot, reader.capturesFor(id), null, now()),
				(inv.hosts as List<Map>).collect { it.name as String })
		}
		return out
	}

	/** Permission, then the clusterId parameter, then the tenant. [cluster, account] or [status, error]. */
	Map clusterFor(ViewModel<Map> model) {
		if (!HvmNetworkPlugin.canRead(model?.user)) return [status: 403, error: NEED_READ]
		Long id = idParam(model, 'clusterId')
		if (id == null) return [status: 400, error: 'Missing or invalid clusterId.']
		Account account = Safe.get { model.user?.account } as Account
		ComputeServerGroup cluster = new Inventory(morpheus).cluster(id, account)
		if (cluster == null) return [status: 404, error: 'Cluster not found.']
		return [cluster: cluster, account: account]
	}

	/** Permission, the serverId parameter, the tenant, an HVM host, and its cluster. */
	Map hostFor(ViewModel<Map> model) {
		if (!HvmNetworkPlugin.canRead(model?.user)) return [status: 403, error: NEED_READ]
		Long id = idParam(model, 'serverId')
		if (id == null) return [status: 400, error: 'Missing or invalid serverId.']
		Account account = Safe.get { model.user?.account } as Account
		Inventory iv = new Inventory(morpheus)
		ComputeServer s = iv.server(id, account)
		if (s == null || !HvmScope.isHvmHost(s)) return [status: 404, error: 'HVM host not found.']
		ComputeServerGroup cluster = iv.clusterOf(s, account)
		if (cluster == null) return [status: 404, error: 'Cluster not found.']
		// The host must be one of the cluster's hosts this account may see (the same list the screens use).
		ComputeServer member = iv.hosts(cluster, account).find { it.id == s.id }
		if (member == null) return [status: 404, error: 'HVM host not found.']
		return [server: member, cluster: cluster, account: account]
	}

	JsonResponse guarded(ViewModel<Map> model, String what, Closure<JsonResponse> body) {
		try {
			return body.call()
		} catch (Throwable t) {
			log.warn("hvm-network: ${what} failed", t)
			return json(model, 500, [ok: false, error: 'Something went wrong. See the Morpheus log (prefix hvm-network:).'])
		}
	}

	long now() { System.currentTimeMillis() }

	static long age(Map inv) { Math.max(0L, System.currentTimeMillis() - ((inv.readAt ?: System.currentTimeMillis()) as Long)) }

	boolean fresh(ViewModel<Map> model) { param(model, 'fresh') == '1' && scriptRequest(model) }

	/**
	 * The plugin script's own fetch: X-Requested-With (a link, an image or a cross-site form can't send it without a
	 * CORS preflight), Sec-Fetch-Site same-origin when sent, and a same-origin Origin or Referer when sent.
	 */
	static boolean scriptRequest(ViewModel<Map> model) {
		def req = Safe.get { model?.request }
		if (req == null) return false
		if (Safe.str { req.getHeader('X-Requested-With') } != 'XMLHttpRequest') return false
		String site = Safe.str { req.getHeader('Sec-Fetch-Site') }
		if (site && site != 'same-origin') return false
		String from = Safe.str { req.getHeader('Origin') } ?: Safe.str { req.getHeader('Referer') }
		if (from) return sameOrigin(req, from)
		return site == 'same-origin'
	}

	/** Actions: POST only, plus everything {@link #scriptRequest} checks. Morpheus's own CSRF filter applies too. */
	static Map postCheck(ViewModel<Map> model) {
		def req = Safe.get { model?.request }
		if (req == null) return [error: 'Request refused.']
		if (Safe.str { req.method } != 'POST') return [error: 'POST only.']
		if (!scriptRequest(model)) return [error: 'Actions start from the plugin page only.']
		return null
	}

	/** Origin (or Referer) host must equal the Host header or the server name; X-Forwarded-Host is not trusted. */
	static boolean sameOrigin(req, String from) {
		if (from == 'null') return false
		String fromHost
		try { fromHost = new URI(from).host?.toLowerCase() } catch (Exception e) { return false }
		if (!fromHost) return false
		Set<String> ours = [Safe.str { req.getHeader('Host') }, Safe.str { req.serverName }]
			.findAll().collect { hostOnly(it as String) }.findAll() as Set
		return ours.contains(fromHost)
	}

	static String hostOnly(String h) {
		String v = h?.split(',')?.getAt(0)?.trim()?.toLowerCase()
		if (!v) return null
		if (v.startsWith('[')) return v.substring(0, v.indexOf(']') + 1)
		return v.replaceFirst(/:\d+$/, '')
	}

	static Long idParam(ViewModel<Map> model, String name) {
		String v = param(model, name)
		return (v ==~ /\d{1,18}/) ? (v as Long) : null
	}

	static String param(ViewModel<Map> model, String name) {
		return Safe.str { model?.request?.getParameter(name) }?.trim()
	}

	static JsonResponse json(ViewModel<Map> model, int status, Map data) {
		JsonResponse r = JsonResponse.of(data)
		r.status = status
		try { r.contentType = JSON_TYPE } catch (Throwable ignored) {}
		try {
			model?.response?.setHeader('Content-Type', JSON_TYPE)
			model?.response?.setHeader('X-Content-Type-Options', 'nosniff')
			model?.response?.setHeader('Cache-Control', 'no-store')
		} catch (Throwable ignored) {}
		return r
	}
}
