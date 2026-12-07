package io.github.grahamfairbank.hvmnetwork

import com.morpheusdata.core.MorpheusContext
import com.morpheusdata.core.MorpheusServices
import com.morpheusdata.core.synchronous.compute.MorpheusSynchronousComputeServerGroupService
import com.morpheusdata.core.synchronous.compute.MorpheusSynchronousComputeServerService
import com.morpheusdata.core.synchronous.network.MorpheusSynchronousNetworkService
import com.morpheusdata.model.Account
import com.morpheusdata.model.Cloud
import com.morpheusdata.model.ComputeServer
import com.morpheusdata.model.ComputeServerGroup
import com.morpheusdata.model.ComputeServerInterface
import com.morpheusdata.model.ComputeServerType
import com.morpheusdata.model.Network
import com.morpheusdata.model.TaskResult
import com.morpheusdata.model.User
import com.morpheusdata.model.projection.ComputeServerIdentityProjection
import com.morpheusdata.views.ViewModel
import io.github.grahamfairbank.hvmnetwork.host.HostCommands
import io.reactivex.rxjava3.core.Single
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import spock.lang.Specification

import java.util.concurrent.ConcurrentLinkedQueue

/** The routes' rules: permission, tenant, host commands only for the plugin script's own request, actions only for its POST with Operate. */
class ControllerSpec extends Specification {

	HvmNetworkPlugin plugin = new HvmNetworkPlugin()

	def cleanup() {
		plugin.onDestroy()
	}
	ConcurrentLinkedQueue<String> commands = new ConcurrentLinkedQueue<>()

	static <T> T withId(T model, Long id) { model.id = id; return model }

	static User user(Map perms = [(HvmNetworkPlugin.READ_PERMISSION): 'read'], Long account = 1L, boolean master = false) {
		return new User(username: 'reader', permissions: perms, account: withId(new Account(masterAccount: master), account))
	}

	static ComputeServer host(Long id) {
		ComputeServer h = withId(new ComputeServer(name: "host-${id}", computeServerType: new ComputeServerType(code: 'mvmHost'), account: withId(new Account(), 1L)), id)
		h.interfaces = [new ComputeServerInterface(name: 'ens34', macAddress: '02:00:00:00:00:01', type: new com.morpheusdata.model.ComputeServerInterfaceType(code: 'physical')), new ComputeServerInterface(name: 'hvmbr0', ipAddress: '192.0.2.10')]
		h.serverGroup = withId(new ComputeServerGroup(name: 'cluster-7'), 7L)
		return h
	}

	static ComputeServer vm(Long id, Long hostId, Long account = 1L) {
		ComputeServer v = withId(new ComputeServer(name: "vm-${id}", computeServerType: new ComputeServerType(code: 'morpheusVm'), account: withId(new Account(), account)), id)
		v.parentServer = withId(new ComputeServerIdentityProjection(name: "host-${hostId}"), hostId)
		ComputeServerInterface nic = new ComputeServerInterface(name: 'eth0', ipAddress: '192.0.2.50', macAddress: '02:00:00:00:00:99')
		nic.network = withId(new Network(name: 'net-100'), 100L)
		v.interfaces = [nic]
		return v
	}

	boolean vswitch = true
	Long networkOwner = 1L
	Map<Long, ComputeServer> extraServers = [:]
	static final boolean HAS_VSWITCH = (Safe.get { cls('model.VirtualSwitch') } != null)
	static Class cls(String name) { Class.forName('com.morpheusdata.' + name) }

	MorpheusContext context(Map exec = [:]) {
		ComputeServerGroup g = withId(new ComputeServerGroup(name: 'cluster-7', owner: withId(new Account(), 1L)), 7L)
		g.cloud = withId(new Cloud(), 3L)
		Map<Long, ComputeServer> all = [6L: host(6L), 8L: host(8L), 10L: vm(10L, 6L), 11L: vm(11L, 8L, 2L)] + extraServers
		MorpheusSynchronousComputeServerService cs = [
			get : { Object... a -> all[a[0] as Long] },
			listById: { Object... a -> (a[0] as List).collect { all[it as Long] }.findAll() },
			listIdentityProjections: { Object... a -> all.values().findAll { it.computeServerType.code != 'mvmHost' }.collect { withId(new ComputeServerIdentityProjection(name: it.name), it.id) } },
			list: { Object... a ->
				def q = a[0]
				if (q.filters.any { it.name == 'serverGroup.id' }) return all.values().findAll { it.computeServerType.code == 'mvmHost' } as List
				return all.values().findAll { it.computeServerType.code != 'mvmHost' } as List
			}] as MorpheusSynchronousComputeServerService
		MorpheusSynchronousComputeServerGroupService gs = [get: { Object... a -> (a[0] as Long) == 7L ? g : null }] as MorpheusSynchronousComputeServerGroupService
		Network n = withId(new Network(name: 'net-100', vlanId: 100, bridgeName: 'hvmbr0', owner: networkOwner == null ? null : withId(new Account(), networkOwner)), 100L)
		// Virtual switch classes exist from Plugin API 1.5.0 only; built by name so this compiles against 1.4.1 too.
		def ns
		if (vswitch && HAS_VSWITCH) {
			def sw = withId(cls('model.VirtualSwitch').newInstance(), 1L)
			sw.name = 'vs0'; sw.bridgeName = 'hvmbr0'; sw.baseType = 'general'; sw.bondMode = 'active-backup'; sw.mtu = 9000
			def seg = cls('model.VirtualSwitchSegment').newInstance()
			seg.virtualSwitch = sw; seg.trafficType = 'vm'; seg.vlanId = 100; seg.interfaceName = 'bond0'
			def up = cls('model.VirtualSwitchUplink').newInstance()
			up.virtualSwitch = sw; up.server = host(6L); up.nic1 = 'ens1f0np0'; up.nic2 = 'eno5np0'; up.syncStatus = 'in-sync'
			def segSvc = [list: { Object... a -> [seg] }].asType(cls('core.synchronous.network.MorpheusSynchronousVirtualSwitchSegmentService'))
			def upSvc = [list: { Object... a -> [up] }].asType(cls('core.synchronous.network.MorpheusSynchronousVirtualSwitchUplinkService'))
			def vss = [list: { Object... a -> [sw] }, getSegment: { -> segSvc }, getUplink: { -> upSvc }]
				.asType(cls('core.synchronous.network.MorpheusSynchronousVirtualSwitchService'))
			ns = [list: { Object... a -> [n] }, listById: { Object... a -> [n] }, getVirtualSwitch: { -> vss }] as MorpheusSynchronousNetworkService
		} else {
			ns = [list: { Object... a -> [n] }, listById: { Object... a -> [n] }] as MorpheusSynchronousNetworkService
		}
		MorpheusServices services = [getComputeServer: { -> cs }, getCluster: { -> gs }, getNetwork: { -> ns }] as MorpheusServices
		return [getServices: { -> services }, getWebRequest: { -> null },
		        executeCommandOnServer: { Object... a ->
			        commands << (a[1] as String)
			        exec.call ? exec.call.call(a[0]) : Single.just(new TaskResult(success: true, exitCode: '0', data: (a[1] as String).contains('--identify') ? '' : SNAPSHOT_OUT))
		        }] as MorpheusContext
	}

	static final String SNAPSHOT_OUT = '@@links\nens34 up 10000 Mb\nens38 down  Mb\n@@end\n'

	ViewModel<Map> post(User u, Map params, Map headers = xhr()) { request(u, params, headers, 'POST') }

	ViewModel<Map> request(User u, Map params, Map headers = xhr(), String method = 'GET') {
		ViewModel<Map> m = new ViewModel<>()
		m.user = u
		m.request = Stub(HttpServletRequest) {
			getParameter(_) >> { String n -> params[n] as String }
			getMethod() >> method
			getHeader(_) >> { String n -> headers[n] as String }
			getServerName() >> 'manager.example.com'
		}
		m.response = Stub(HttpServletResponse)
		return m
	}

	static Map xhr(Map extra = [:]) { ['X-Requested-With': 'XMLHttpRequest', 'Host': 'manager.example.com', 'Sec-Fetch-Site': 'same-origin'] + extra }

	def "every route needs Read, and a role at 'none' is refused"() {
		given:
		HvmNetworkController c = new HvmNetworkController(plugin, context())

		expect:
		c.inventory(request(user([(HvmNetworkPlugin.READ_PERMISSION): 'none']), [clusterId: '7'])).status == 403
		c.read(request(user([:]), [clusterId: '7'])).status == 403
		c.topology(request(user([:]), [clusterId: '7'])).status == 403
		c.compare(request(user([:]), [clusterId: '7', hostIds: '6,8'])).status == 403
		c.hostPorts(request(user([:]), [serverId: '6'])).status == 403
		c.vmPath(request(user([:]), [serverId: '10'])).status == 403
		c.status(request(user([:]), [:])).status == 403
		c.status(request(user(), [:])).status == 200
		commands.isEmpty()
	}

	def "Operate alone also grants Read"() {
		expect:
		HvmNetworkPlugin.canRead(user([(HvmNetworkPlugin.OPERATE_PERMISSION): 'full']))
		!HvmNetworkPlugin.canOperate(user())
	}

	def "a bad or unknown cluster id, or another tenant's cluster, is refused before any read"() {
		given:
		HvmNetworkController c = new HvmNetworkController(plugin, context())

		expect:
		c.inventory(request(user(), [clusterId: 'abc'])).status == 400
		c.inventory(request(user(), [:])).status == 400
		c.inventory(request(user(), [clusterId: '99'])).status == 404
		c.read(request(user(), [clusterId: '7'], xhr())).status == 200
		c.read(request(user(new HashMap([(HvmNetworkPlugin.READ_PERMISSION): 'read']), 2L), [clusterId: '7'])).status == 404
		c.topology(request(user(new HashMap([(HvmNetworkPlugin.READ_PERMISSION): 'read']), 2L), [clusterId: '7'])).status == 404
		c.hostPorts(request(user(new HashMap([(HvmNetworkPlugin.READ_PERMISSION): 'read']), 2L), [serverId: '6'])).status == 404
		c.hostPorts(request(user(), [serverId: '10'])).status == 404
		c.hostPorts(request(user(), [serverId: 'x'])).status == 400
		c.inventory(request(user(new HashMap([(HvmNetworkPlugin.READ_PERMISSION): 'read']), 2L, true), [clusterId: '7'])).status == 200
	}

	def "inventory: hosts, interfaces, networks with VLAN IDs, VMs with NICs; other tenants' VMs hidden"() {
		given:
		HvmNetworkController c = new HvmNetworkController(plugin, context())

		when:
		Map d = c.inventory(request(user(), [clusterId: '7'])).data as Map

		then:
		d.ok
		d.hosts*.name == ['host-6', 'host-8']
		d.hosts[0].interfaces*.name == ['ens34', 'hvmbr0']
		d.networks == [[id: 100L, name: 'net-100', vlanId: 100, type: null, bridgeName: 'hvmbr0', vswitchName: null, cidr: null]]
		d.vms*.name == ['vm-10']
		d.vms[0].nics[0].vlanId == 100
		d.vms[0].nics[0].networkName == 'net-100'
		d.vms[0].hostId == 6L
		d.someVmsHidden == true
		!d.containsKey('diagnostics')
		commands.isEmpty()
	}

	@spock.lang.Requires({ ControllerSpec.HAS_VSWITCH })
	def "inventory (9.1): virtual switches with bond mode, segments with VLANs and per-host uplink NICs"() {
		given:
		HvmNetworkController c = new HvmNetworkController(plugin, context())

		when:
		Map d = c.inventory(request(user(), [clusterId: '7'])).data as Map

		then:
		d.virtualSwitchesAvailable == true
		d.virtualSwitches.size() == 1
		d.virtualSwitches[0].name == 'vs0'
		d.virtualSwitches[0].bridgeName == 'hvmbr0'
		d.virtualSwitches[0].bondMode == 'active-backup'
		d.virtualSwitches[0].segments == [[trafficType: 'vm', vlanId: 100, interfaceName: 'bond0', ipAddress: null, mtu: null, ovsBridge: null, status: null]]
		d.virtualSwitches[0].uplinks == [[serverId: 6L, nic1: 'ens1f0np0', nic2: 'eno5np0', syncStatus: 'in-sync']]
	}

	def "inventory (9.0): no virtual switch service is not an error"() {
		given:
		vswitch = false
		HvmNetworkController c = new HvmNetworkController(plugin, context())

		when:
		Map d = c.inventory(request(user(), [clusterId: '7'])).data as Map

		then:
		d.ok
		d.virtualSwitches == []
		d.virtualSwitchesAvailable == false
		d.hosts.size() == 2
	}

	def "read: the plugin script's request runs exactly the fixed snapshot on each host, and returns status only"() {
		given:
		HvmNetworkController c = new HvmNetworkController(plugin, context())

		when:
		Map d = c.read(request(user(), [clusterId: '7'])).data as Map

		then:
		d.ok
		d.hosts*.hostName == ['host-6', 'host-8']
		d.hosts.every { it.ok && !it.containsKey('snapshot') }
		commands.toList() == [HostCommands.SNAPSHOT, HostCommands.SNAPSHOT]
	}

	def "read: a link, a new tab or a cross-site page is refused and runs nothing"() {
		given:
		HvmNetworkController c = new HvmNetworkController(plugin, context())

		expect:
		c.read(request(user(), [clusterId: '7'], headers)).status == 403
		c.read(request(user(), [serverId: '6'], headers)).status == 403
		commands.isEmpty()

		where:
		headers << [
			['Host': 'manager.example.com', 'Sec-Fetch-Site': 'none', 'Sec-Fetch-Mode': 'navigate'],
			xhr(['Sec-Fetch-Site': 'cross-site']),
			xhr(['Sec-Fetch-Site': 'same-site']),
			xhr(['Origin': 'https://evil.example.net']),
			xhr(['Origin': 'null']),
			['X-Requested-With': 'XMLHttpRequest', 'Host': 'manager.example.com'],
			xhr(['Referer': 'https://manager.example.com.evil.net/x']),
		]
	}

	def "read: a same-origin Origin or Referer with a port is accepted"() {
		given:
		HvmNetworkController c = new HvmNetworkController(plugin, context())

		expect:
		c.read(request(user(), [clusterId: '7'], xhr(['Origin': 'https://manager.example.com:443']))).status == 200
		c.read(request(user(), [serverId: '6'], xhr(['Referer': 'https://manager.example.com/infrastructure/servers/6']))).status == 200
	}

	def "read: a second read within a minute comes from the cache; fresh=1 within 10 seconds does too"() {
		given:
		HvmNetworkController c = new HvmNetworkController(plugin, context())

		when:
		c.read(request(user(), [clusterId: '7']))
		Map second = c.read(request(user(), [clusterId: '7'])).data as Map

		then:
		commands.size() == 2
		second.hosts.every { it.cached }

		when:
		c.read(request(user(), [clusterId: '7', fresh: '1']))

		then: 'no user can make the plugin read a host more than once in 10 seconds (HostReaderSpec covers the later read)'
		commands.size() == 2
	}

	def "read: a host that fails or does not answer is reported with a reason, the others still are"() {
		given:
		HvmNetworkController c = new HvmNetworkController(plugin, context(call: { ComputeServer h ->
			h.id == 6L ? Single.just(new TaskResult(success: false, error: 'Unable to reach server over agent communications\nretry')) :
				Single.just(new TaskResult(success: true, data: SNAPSHOT_OUT))
		}))

		when:
		Map d = c.read(request(user(), [clusterId: '7'])).data as Map

		then:
		!d.hosts[0].ok
		d.hosts[0].error == 'Morpheus could not reach the host through its agent.'
		!d.toString().contains('retry')
		d.hosts[1].ok
	}

	def "the screens run no host command: topology, host ports, VM path and compare use cached readings only"() {
		given:
		HvmNetworkController c = new HvmNetworkController(plugin, context())

		when:
		Map t = c.topology(request(user(), [clusterId: '7'], ['Host': 'manager.example.com'])).data as Map
		Map hp = c.hostPorts(request(user(), [serverId: '6'])).data as Map
		Map vp = c.vmPath(request(user(), [serverId: '10'])).data as Map
		Map cmp = c.compare(request(user(), [clusterId: '7', hostIds: '6,8'])).data as Map

		then:
		commands.isEmpty()
		t.ok && t.hosts*.name == ['host-6', 'host-8']
		t.hosts.every { it.reading.state == 'none' }
		hp.ok && hp.host.name == 'host-6'
		hp.ports*.name == ['ens34']
		hp.ports[0].link == 'unknown'
		!hp.canOperate
		vp.ok && vp.vm.name == 'vm-10' && vp.host.name == 'host-6'
		cmp.ok && cmp.hosts*.name == ['host-6', 'host-8']

		when: 'after a reading'
		c.read(request(user(), [serverId: '6']))
		hp = c.hostPorts(request(user(), [serverId: '6'])).data as Map

		then:
		commands.size() == 1
		hp.ports*.name == ['ens34', 'ens38']
		hp.ports*.link == ['up', 'down']
		hp.host.reading.state == 'ok'
	}

	def "compare takes 2 to 6 hosts of the cluster"() {
		given:
		HvmNetworkController c = new HvmNetworkController(plugin, context())

		expect:
		c.compare(request(user(), [clusterId: '7', hostIds: '6'])).status == 400
		c.compare(request(user(), [clusterId: '7', hostIds: '1,2,3,4,5,6,7'])).status == 400
		c.compare(request(user(), [clusterId: '7', hostIds: '6,99'])).status == 404
		c.compare(request(user(), [clusterId: '7', hostIds: '6, 8'])).status == 200
	}

	def "VM path: a VM of another tenant is not found; a VM not on an HVM host says so"() {
		given:
		ComputeServer esx = withId(new ComputeServer(name: 'esx-1', computeServerType: new ComputeServerType(code: 'esxi'), account: withId(new Account(), 1L)), 20L)
		ComputeServer other = vm(21L, 20L)
		extraServers = [20L: esx, 21L: other]
		HvmNetworkController c = new HvmNetworkController(plugin, context())

		expect:
		c.vmPath(request(user(), [serverId: '11'])).status == 404
		c.vmPath(request(user(), [serverId: '21'])).data.notHvm == true
	}

	def "blink and capture need Operate, a POST from the plugin page, and a port from the host's last reading"() {
		given:
		User operator = user([(HvmNetworkPlugin.OPERATE_PERMISSION): 'full'])
		HvmNetworkController c = new HvmNetworkController(plugin, context())

		expect: 'Read alone, a GET, or a cross-site POST is refused'
		c.blink(post(user(), [serverId: '6', port: 'ens34'])).status == 403
		c.blink(request(operator, [serverId: '6', port: 'ens34'])).status == 403
		c.blink(post(operator, [serverId: '6', port: 'ens34'], xhr(['Origin': 'https://evil.example.net']))).status == 403
		c.capture(post(operator, [serverId: '6', port: 'ens34', protocol: 'lldp'], ['Host': 'manager.example.com'])).status == 403
		c.blink(post(operator, [serverId: '6', port: 'ens34;reboot'])).status == 400
		c.blink(post(operator, [serverId: '10', port: 'ens34'])).status == 404

		and: 'before a reading the port is unknown'
		c.blink(post(operator, [serverId: '6', port: 'ens34'])).status == 409
		commands.isEmpty()
	}

	def "blink: an operator's POST blinks a known port, audit-logged, and the host ports screen shows it"() {
		given:
		User operator = user([(HvmNetworkPlugin.OPERATE_PERMISSION): 'full'])
		HvmNetworkController c = new HvmNetworkController(plugin, context())
		c.read(request(operator, [serverId: '6']))

		when:
		Map b = c.blink(post(operator, [serverId: '6', port: 'ens34'])).data as Map
		Map hp = c.hostPorts(request(operator, [serverId: '6'])).data as Map

		then:
		b.ok
		b.untilMs > 55_000L
		hp.canOperate
		hp.ports.find { it.name == 'ens34' }.blink.untilMs > 0
		commands.toList()[0] == HostCommands.SNAPSHOT

		when:
		Map cap = c.capture(post(operator, [serverId: '6', port: 'ens34', protocol: 'stp'])).data as Map

		then:
		!cap.ok
	}

	def "hosts of another tenant are neither listed nor read"() {
		given:
		ComputeServer foreign = host(12L)
		foreign.account = withId(new Account(), 2L)
		extraServers = [12L: foreign]
		HvmNetworkController c = new HvmNetworkController(plugin, context())

		when:
		Map inv = c.inventory(request(user(), [clusterId: '7'])).data as Map
		Map read = c.read(request(user(), [clusterId: '7'])).data as Map

		then:
		inv.hosts*.name == ['host-6', 'host-8']
		read.hosts*.hostName == ['host-6', 'host-8']
		commands.size() == 2
		c.hostPorts(request(user(), [serverId: '12'])).status == 404
		c.read(request(user(), [serverId: '12'])).status == 404
	}

	def "networks fail closed for tenant users: no owner means not shown, and the NIC keeps no network or VLAN"() {
		given:
		networkOwner = null
		HvmNetworkController c = new HvmNetworkController(plugin, context())

		when:
		Map tenant = c.inventory(request(user(), [clusterId: '7'])).data as Map

		then:
		tenant.networks == []
		tenant.vms[0].nics[0].networkId == null
		tenant.vms[0].nics[0].networkName == null
		tenant.vms[0].nics[0].vlanId == null

		when: 'the master tenant still sees it'
		Map master = c.inventory(request(user(new HashMap([(HvmNetworkPlugin.READ_PERMISSION): 'read']), 9L, true), [clusterId: '7'])).data as Map

		then:
		master.networks*.vlanId == [100]
		!master.containsKey('diagnostics')
	}

	def "inventory is cached per cluster and tenant view; fresh=1 within 10 seconds still uses the cache"() {
		given:
		int reads = 0
		MorpheusContext ctx = context()
		def svc = ctx.services.computeServer
		HvmNetworkController c = new HvmNetworkController(plugin, ctx)
		plugin.inventoryCache().clear()

		when:
		Map a = c.inventory(request(user(), [clusterId: '7'])).data as Map
		Map b = c.inventory(request(user(), [clusterId: '7', fresh: '1'])).data as Map
		Map m = c.inventory(request(user(new HashMap([(HvmNetworkPlugin.READ_PERMISSION): 'read']), 9L, true), [clusterId: '7'])).data as Map

		then:
		a.readAt == b.readAt
		m.readAt >= a.readAt
		m.vms.size() == 2
		a.vms.size() == 1
	}

	def "the cluster tab shows only for Read, the cluster's tenant and HVM-like clusters, with no service call"() {
		given:
		MorpheusContext ctx = Mock(MorpheusContext)
		HvmNetworkClusterTabProvider t = new HvmNetworkClusterTabProvider(plugin, ctx)
		ComputeServerGroup g = withId(new ComputeServerGroup(name: 'c', owner: withId(new Account(), 1L)), 7L)
		ComputeServerGroup k8s = withId(new ComputeServerGroup(name: 'k', owner: withId(new Account(), 1L), type: new com.morpheusdata.model.ComputeServerGroupType(code: 'kubernetes-cluster')), 8L)

		when:
		List<Boolean> shown = [t.show(g, user(), user().account), t.show(g, user([:]), user().account),
			t.show(g, user(), withId(new Account(), 2L)), t.show(g, user(), withId(new Account(masterAccount: true), 2L)),
			t.show(k8s, user(), user().account), t.show(null, user(), user().account)]

		then:
		shown == [true, false, false, true, false, false]
		0 * ctx._
	}
}
