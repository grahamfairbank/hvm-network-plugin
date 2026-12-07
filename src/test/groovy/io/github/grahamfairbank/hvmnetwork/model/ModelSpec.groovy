package io.github.grahamfairbank.hvmnetwork.model

import groovy.json.JsonSlurper
import io.github.grahamfairbank.hvmnetwork.parse.CaptureFrame
import io.github.grahamfairbank.hvmnetwork.parse.HostSnapshot
import io.github.grahamfairbank.hvmnetwork.parse.Neighbor
import spock.lang.Specification

import static io.github.grahamfairbank.hvmnetwork.Fixtures.C
import static io.github.grahamfairbank.hvmnetwork.Fixtures.text

/**
 * The screens' models on the lab fabric (masked, Dec 7, 2026): inventory from Morpheus 9.1 (two hosts, four virtual
 * switches, VLANs 101-104 on vs-data, live migration VLAN 30, NFS VLAN 40, untagged management and iSCSI) and each
 * host's snapshot. Host 4 is snapshot-host-1, host 5 snapshot-host-2.
 */
class ModelSpec extends Specification {

	static final long NOW = 1_000_000L

	static Map inventory() { new JsonSlurper().parseText(text(C, 'inventory.json')) as Map }
	static HostSnapshot snap(int n) { HostSnapshot.parse(text(C, "snapshot-host-${n}.txt")) }
	static Map readings(HostSnapshot a = snap(1), HostSnapshot b = snap(2)) {
		[(4L): [ok: true, readAt: NOW - 5_000L, snapshot: a], (5L): [ok: true, readAt: NOW - 5_000L, snapshot: b]]
	}
	static List<Map> ports(Map inv, Long id, HostSnapshot s) {
		Ports.rows(id, (inv.hosts as List<Map>).find { it.id == id }, inv.virtualSwitches as List<Map>, s, null, null, NOW)
	}
	/** Host 2's ens40 has lost link (and so left its bond). */
	static HostSnapshot ens40Down() {
		String t = text(C, 'snapshot-host-2.txt').replace('ens40 up 10000 Mb', 'ens40 down  Mb')
		t = t.replaceFirst(/(Slave Interface: ens40\nMII Status:) up/, '$1 down')
		t = t.replace('Currently Active Slave: ens40', 'Currently Active Slave: ens39')
		return HostSnapshot.parse(t)
	}

	def "snapshot: every section of a real host's output is read"() {
		when:
		HostSnapshot s = snap(1)

		then:
		s.complete
		s.problems == []
		s.ports*.name == ['ens34', 'ens35', 'ens38', 'ens39', 'ens40', 'ens41', 'ens42']
		s.ports.find { it.name == 'ens38' }.state == 'down'
		s.bonds.keySet() == ['hvmup3', 'hvmup4'] as Set
		s.bonds.hvmup3.activeMember == 'ens40'
		s.bonds.hvmup4.lacpNegotiated() == false
		s.bondOf('ens41') == 'hvmup4'
		s.drivers.ens39.driver == 'vmxnet3'
		s.drivers.ens39.version == '1.9.0.0-k-NAPI'
		s.moduleUnsupported.contains('ens39')
		s.modules.isEmpty()
		s.lldpdState == 'active'
		s.lldpdInstalled
		s.daemonNeighbors.find { it.port == 'ens40' }.systemName == 'leaf-b'
		s.listenerNeighbors.find { it.port == 'ens41' }.portId == 'swp3'
	}

	def "snapshot: output cut off before @@end is marked incomplete, and what arrived still counts"() {
		when:
		String t = text(C, 'snapshot-host-1.txt')
		HostSnapshot s = HostSnapshot.parse(t.substring(0, t.indexOf('@@lldpd')))

		then:
		!s.complete
		s.ports.size() == 7
		s.lldpdState == null
	}

	def "snapshot: lldpd not installed is not an error"() {
		when:
		String t = text(C, 'snapshot-host-1.txt')
		String lldpd = t.substring(t.indexOf('@@lldpd'), t.indexOf('@@listener'))
		HostSnapshot s = HostSnapshot.parse(t.replace(lldpd, '@@lldpd\ninactive\nsudo: lldpcli: command not found\n'))

		then:
		s.problems == []
		s.lldpdState == 'inactive'
		!s.lldpdInstalled
		s.daemonNeighbors == []
		s.listenerNeighbors.size() == 7
	}

	def "capture frames: LLDP and CDPv2 neighbors from tcpdump output"() {
		when:
		Neighbor cdp = CaptureFrame.parse(text(C, 'tcpdump-cdp-capture.txt'), 'ens40')
		Neighbor lldp = CaptureFrame.parse(text(C, 'tcpdump-lldp-capture.txt'), 'ens39')

		then:
		cdp.protocol.startsWith('CDP')
		cdp.systemName == 'leaf-b'
		cdp.portId == 'peer-1 vs-data member'
		cdp.source == 'capture'
		lldp.protocol == 'LLDP'
		lldp.systemName == 'peer-1'
		lldp.portDescription == 'ens39'
		lldp.ttlSeconds == 120
		CaptureFrame.parse('tcpdump: listening on ens39\n0 packets captured\n', 'ens39') == null
	}

	def "host ports: uplink, role, link, cable and upstream per port, in the method order"() {
		when:
		Map inv = inventory()
		List<Map> rows = ports(inv, 4L, snap(1))
		Map r = rows.collectEntries { [(it.name): it] }

		then:
		rows*.name == ['ens34', 'ens35', 'ens38', 'ens39', 'ens40', 'ens41', 'ens42']
		r.ens40.uplink.switchName == 'vs-data'
		r.ens40.uplink.mode == 'Active-backup'
		r.ens40.uplink.role == 'active'
		r.ens39.uplink.role == 'standby'
		r.ens41.uplink.mode == 'LACP'
		r.ens41.uplink.role == 'LACP not negotiated'
		r.ens41.uplink.warn
		r.ens39.link == 'up'
		r.ens39.speedMbps == 10000
		r.ens39.cable == [label: 'Virtual adapter', detail: 'vmxnet3']
		r.ens39.upstream.heard
		r.ens39.upstream.switch == 'leaf-a'
		r.ens39.upstream.port == 'swp1'
		r.ens39.upstream.source == 'LLDP daemon'
		r.ens40.upstream.switch == 'leaf-b'
		r.ens38.link == 'down'
		r.ens38.speedMbps == null
		r.ens38.uplink.switchName == null
		!r.ens38.upstream.heard
		r.ens38.upstream.reason.startsWith('No link')
		!r.ens38.upstream.canCapture
	}

	def "host ports: other servers heard through a switch without LLDP are not taken for the switch"() {
		when:
		Map r = ports(inventory(), 4L, snap(1)).collectEntries { [(it.name): it] }

		then: 'ens34 hears two lldpd servers (one outside the cluster); ens39 hears the leaf'
		r.ens34.upstream.heard
		r.ens34.upstream.peerHost
		r.ens34.upstream.more == 1
		!r.ens39.upstream.peerHost
		Ports.looksLikeServer(new Neighbor(portId: 'swp1', systemDescription: 'Ubuntu 26.04 LTS')) == false
		Ports.looksLikeServer(new Neighbor(portId: '02:00:00:00:00:01', systemDescription: 'Cumulus Linux version 5.9')) == false
		Ports.looksLikeServer(new Neighbor(portIdType: 'mac', portId: '02:00:00:00:00:01', systemDescription: 'Rocky Linux 9.4')) == true
	}

	def "host ports: with the LLDP daemon stopped, the listener answers; with nothing heard, the row says why"() {
		given:
		Map inv = inventory()
		HostSnapshot s = snap(1)
		s.lldpdState = 'inactive'

		when:
		Map r = ports(inv, 4L, s).collectEntries { [(it.name): it] }

		then:
		r.ens39.upstream.source == 'Network listener'
		r.ens39.upstream.switch == 'leaf-a'

		when:
		s.listenerNeighbors = []
		r = ports(inv, 4L, s).collectEntries { [(it.name): it] }

		then:
		!r.ens39.upstream.heard
		r.ens39.upstream.canCapture
		r.ens39.upstream.reason.contains('LLDP daemon is not running')
	}

	def "host ports: a finished capture fills in upstream; a running one says it is listening"() {
		given:
		Map inv = inventory()
		HostSnapshot s = snap(1)
		s.lldpdState = 'inactive'; s.listenerNeighbors = []
		Neighbor n = CaptureFrame.parse(text(C, 'tcpdump-cdp-capture.txt'), 'ens40')
		Map caps = [ens40: [state: 'done', protocol: 'cdp', heard: true, neighbor: n, readAt: NOW - 1_000L],
		            ens39: [state: 'running', protocol: 'lldp', startedAt: NOW - 1_000L]]

		when:
		Map r = Ports.rows(4L, null, inv.virtualSwitches as List<Map>, s, caps, [ens39: [until: NOW + 30_000L]], NOW).collectEntries { [(it.name): it] }

		then:
		r.ens40.upstream.heard
		r.ens40.upstream.switch == 'leaf-b'
		r.ens40.upstream.source == 'CDPv2 capture'
		r.ens39.upstream.reason == 'Listening for LLDP…'
		r.ens39.blink.untilMs == 30_000L
	}

	def "host ports: before any reading, the ports come from Morpheus's inventory"() {
		when:
		Map inv = inventory()
		List<Map> rows = ports(inv, 4L, null)

		then:
		rows*.name == ['ens34', 'ens35', 'ens38', 'ens39', 'ens40', 'ens41', 'ens42']
		rows.every { it.link == 'unknown' && it.upstream.reason == 'Not read yet.' }
		rows.find { it.name == 'ens39' }.uplink.switchName == 'vs-data'
	}

	def "link states: only up is up; down-like kernel states are down; the rest is unknown"() {
		expect:
		Ports.linkState(state) == expected

		where:
		state            | expected
		'up'             | 'up'
		'down'           | 'down'
		'lowerlayerdown' | 'down'
		'unknown'        | 'unknown'
		null             | 'unknown'
	}

	def "topology: lanes from networks and host segments, tied to switches by bridge name"() {
		when:
		Map t = Topology.build(inventory(), readings(), NOW)
		Map<Object, Map> lane = (t.lanes as List<Map>).collectEntries { [(it.vlanId ?: it.label), it] }

		then:
		(t.lanes as List<Map>).collect { it.vlanId } == [null, null, 30, 40, 101, 102, 103, 104]
		lane['Management'].switchName == 'vs0'
		lane['Management'].hostTraffic == 'Management'
		lane['iSCSI storage'].switchName == 'iscsi'
		lane[30].label == 'Live migration'
		lane[30].switchName == 'vs-data'
		lane[40].label == 'NFS storage'
		lane[40].switchName == 'vs-nfs'
		lane[101].switchName == 'vs-data'
		lane[101].kind == 'vm'
	}

	def "topology: host rows carry the host IP, uplink and link n of m; the LACP bond is a warning"() {
		when:
		Map t = Topology.build(inventory(), readings(), NOW)
		Map h = (t.hosts as List<Map>).find { it.id == 4L }
		Map<Object, Map> row = (h.rows as List<Map>).collectEntries { [(it.vlanId ?: it.label), it] }

		then:
		(h.uplinks as List<Map>)*.name == ['iscsi', 'vs-data', 'vs-nfs', 'vs0']
		(h.uplinks as List<Map>).find { it.name == 'vs-data' }.upstreamSwitches == ['leaf-a', 'leaf-b']
		(h.uplinks as List<Map>).find { it.name == 'vs-nfs' }.lacp == false
		row[30].hostIp != null
		row[40].hostIp != null
		row['Management'].hostIp != null
		row['iSCSI storage'].hostIp != null
		row[101].hostIp == null
		row[101].uplink == 'vs-data'
		row[101].up == 2 && row[101].total == 2 && row[101].state == 'all'
		h.missing == []
		h.reading.state == 'ok'
		h.reading.ageMs == 5_000L
		(t.warnings as List<Map>)*.text == ['peer-1: vs-nfs: LACP did not negotiate with the switch.', 'peer-2: vs-nfs: LACP did not negotiate with the switch.']
		(h.notes as List<Map>).find { it.text.startsWith('vs-data') }.text == 'vs-data (Active-backup) carries VLAN 30, 101, 102, 103 and 104 tagged on one trunk.'
		(h.notes as List<Map>).find { it.text.startsWith('vs-nfs') }.warn
		(h.vms as List<Map>)*.name.sort() == ['net-app-01', 'net-edge-01']
		(h.vms as List<Map>).find { it.name == 'net-edge-01' }.nics*.laneId == ['net-4', 'net-2']
	}

	def "topology: before any reading, link is unknown and no warning is made up"() {
		when:
		Map t = Topology.build(inventory(), [:], NOW)
		Map h = (t.hosts as List<Map>)[0]

		then:
		(h.rows as List<Map>).every { it.state == 'unknown' }
		t.warnings == []
		h.reading.state == 'none'
	}

	def "topology: a host without a switch's uplink misses its lanes, and that is a warning"() {
		given:
		Map inv = inventory()
		Map vsData = (inv.virtualSwitches as List<Map>).find { it.name == 'vs-data' }
		vsData.uplinks = (vsData.uplinks as List<Map>).findAll { it.serverId != 5 }

		when:
		Map t = Topology.build(inv, readings(), NOW)
		Map h5 = (t.hosts as List<Map>).find { it.id == 5L }

		then:
		(h5.missing as List<Map>)*.laneId.size() == 5
		(t.warnings as List<Map>).any { it.hostId == 5L && it.text == 'App (VLAN 101) is not on peer-2.' }
	}

	def "compare: the same host build matches; port numbers on the switch may differ"() {
		when:
		Map inv = inventory()
		Map t = Topology.build(inv, readings(), NOW)
		Map c = Compare.build(t, [(4L): ports(inv, 4L, snap(1)), (5L): ports(inv, 5L, snap(2))], [4L, 5L])
		Map<String, Map> row = (c.rows as List<Map>).collectEntries { [(it.item): it] }

		then:
		row['ens39 (vs-data)'].values == ['Up, 10 Gb, leaf-a swp1', 'Up, 10 Gb, leaf-a swp2']
		row['ens39 (vs-data)'].match
		row['Cabling pattern'].values[0] == 'vs-data split across leaf-a and leaf-b; vs-nfs on leaf-a only'
		row['Cabling pattern'].match
		row['vs-nfs active members'].values == ['2 of 2, LACP not negotiated', '2 of 2, LACP not negotiated']
		row['vs-data mode'].values == ['Active-backup, ens40 active', 'Active-backup, ens40 active']
		c.differences == 0
		c.findings == []
	}

	def "compare: a port down shows as a difference with its consequence; missing VLANs show who cannot move"() {
		given:
		Map inv = inventory()
		Map t = Topology.build(inv, readings(snap(1), ens40Down()), NOW)

		when:
		Map c = Compare.build(t, [(4L): ports(inv, 4L, snap(1)), (5L): ports(inv, 5L, ens40Down())], [4L, 5L])
		Map<String, Map> row = (c.rows as List<Map>).collectEntries { [(it.item): it] }

		then:
		!row['ens40 (vs-data)'].match
		row['ens40 (vs-data)'].values[1] == 'Down, last heard leaf-b swp2'
		row['vs-data active members'].values == ['2 of 2', '1 of 2']
		row['vs-data mode'].values[1] == 'Active-backup, ens39 active'
		c.findings*.title == ['vs-data on peer-2 is on one port']

		when: 'host 5 loses its vs-data uplink'
		Map vsData = (inv.virtualSwitches as List<Map>).find { it.name == 'vs-data' }
		vsData.uplinks = (vsData.uplinks as List<Map>).findAll { it.serverId != 5 }
		t = Topology.build(inv, readings(), NOW)
		c = Compare.build(t, [(4L): ports(inv, 4L, snap(1)), (5L): ports(inv, 5L, snap(2))], [4L, 5L])

		then:
		(c.rows as List<Map>).find { it.item == 'VLANs carried' }.values[1].startsWith('3 carried, missing VLAN 30')
		c.findings.find { it.kind == 'Migration impact' }.title == '2 VMs cannot move to peer-2'
		c.findings.find { it.kind == 'Migration impact' }.text.contains('App (VLAN 101) not present')
	}

	def "a VLAN configured on a host whose uplink has no link: the VM cannot run there, and compare says why"() {
		given: 'vs-data down on host 5 (both members)'
		Map inv = inventory()
		String t = text(C, 'snapshot-host-2.txt').replace('ens39 up 10000 Mb', 'ens39 down  Mb').replace('ens40 up 10000 Mb', 'ens40 down  Mb')
		HostSnapshot dead = HostSnapshot.parse(t)
		Map topo = Topology.build(inv, readings(snap(1), dead), NOW)
		Map vm = (inv.vms as List<Map>).find { it.name == 'net-edge-01' }

		when:
		Map p = VmPath.build(topo, vm, ports(inv, 4L, snap(1)))
		Map c = Compare.build(topo, [(4L): ports(inv, 4L, snap(1)), (5L): ports(inv, 5L, dead)], [4L, 5L])

		then:
		p.canRunOn*.name == ['peer-1']
		p.cannotRunOn[0].missing == ['DMZ (VLAN 103) has no link (vs-data down)', 'App (VLAN 101) has no link (vs-data down)']
		!(c.rows as List<Map>).find { it.item == 'VLANs carried' }.match
		(c.rows as List<Map>).find { it.item == 'VLANs carried' }.values[1].contains('no link on')
		c.findings.find { it.kind == 'Migration impact' }.title == '2 VMs cannot move to peer-2'
	}

	def "VM path: NICs to VLANs to the host uplink and its ports, and where the VM can run"() {
		when:
		Map inv = inventory()
		Map t = Topology.build(inv, readings(), NOW)
		Map vm = (inv.vms as List<Map>).find { it.name == 'net-edge-01' }
		Map p = VmPath.build(t, vm, ports(inv, 4L, snap(1)))

		then:
		p.host.name == 'peer-1'
		p.nics*.vlanId == [103, 101]
		p.nics[0].uplink.name == 'vs-data'
		p.nics[0].uplink.up == 2
		p.nics[0].ports*.name == ['ens39', 'ens40']
		p.nics[0].ports*.upstream == ['leaf-a swp1', 'leaf-b swp1']
		p.nics[0].ports*.role == ['standby', 'active']
		p.canRunOn*.name == ['peer-1', 'peer-2']
		p.cannotRunOn == []
		p.redundancy == [[name: 'vs-data', up: 2, total: 2, state: 'all', switches: ['leaf-a', 'leaf-b']]]

		when: 'host 5 has no vs-data uplink'
		Map vsData = (inv.virtualSwitches as List<Map>).find { it.name == 'vs-data' }
		vsData.uplinks = (vsData.uplinks as List<Map>).findAll { it.serverId != 5 }
		p = VmPath.build(Topology.build(inv, readings(), NOW), vm, ports(inv, 4L, snap(1)))

		then:
		p.canRunOn*.name == ['peer-1']
		p.cannotRunOn[0].name == 'peer-2'
		p.cannotRunOn[0].missing.size() == 2
	}

	/** A generated cluster at the brief's target: 16 hosts, 500 VMs, 40 VLANs, 6 switches, a snapshot per host. */
	static Map bigCluster() {
		List<Map> hosts = (1..16).collect { int h ->
			[id: (100 + h) as Long, name: "host-${h}".toString(), interfaces: (1..12).collect { int p -> [name: "ens${p}".toString(), type: 'physical'] } +
				[[name: 'hvmbr0', type: 'bridge', ip: "192.0.2.${h}".toString()], [name: 'hvmbr3.30', type: 'vlan', ip: "198.51.100.${h}".toString()]]]
		}
		List<Map> switches = (0..5).collect { int s ->
			[id: s + 1, name: "vs-${s}".toString(), bondMode: s == 0 ? null : (s % 2 ? 'active-backup' : '802.3ad'), bridgeName: "hvmbr${s}".toString(), uplinkName: "hvmup${s}".toString(),
			 segments: s == 3 ? [[trafficType: 'vm'], [trafficType: 'live-migration', vlanId: 30]] : [[trafficType: s == 0 ? 'management' : 'vm']],
			 uplinks: hosts.collect { Map h -> [serverId: h.id, nic1: "ens${s * 2 + 1}".toString(), nic2: s == 0 ? null : "ens${s * 2 + 2}".toString(), syncStatus: 'in-sync'] }]
		}
		List<Map> networks = (1..40).collect { int n -> [id: n as Long, name: "net-${n}".toString(), vlanId: 100 + n, bridgeName: "hvmbr${1 + n % 5}".toString()] }
		List<Map> vms = (1..500).collect { int v ->
			[id: (1000 + v) as Long, name: "vm-${v}".toString(), hostId: (101 + v % 16) as Long, powerState: 'on',
			 nics: (0..(v % 3)).collect { int k -> [name: "net${k}".toString(), networkId: (1 + (v + k * 7) % 40) as Long, vlanId: 101 + (v + k * 7) % 40] }]
		}
		return [cluster: [id: 1, name: 'big'], hosts: hosts, virtualSwitches: switches, networks: networks, vms: vms]
	}

	static HostSnapshot bigSnapshot() {
		StringBuilder t = new StringBuilder('@@links\n')
		(1..12).each { t << "ens${it} up 25000 Mb\n" }
		(1..5).each { int s -> t << "@@bond hvmup${s}\nBonding Mode: fault-tolerance (active-backup)\nCurrently Active Slave: ens${s * 2 + 1}\nMII Status: up\n\n" +
			"Slave Interface: ens${s * 2 + 1}\nMII Status: up\nSpeed: 25000 Mbps\nLink Failure Count: 0\n\nSlave Interface: ens${s * 2 + 2}\nMII Status: up\nSpeed: 25000 Mbps\nLink Failure Count: 0\n" }
		t << '@@listener\nLINK  SYSTEM-NAME SYSTEM-DESCRIPTION CHASSIS-ID PORT-ID PORT-DESCRIPTION CAPS\n'
		(1..12).each { t << "ens${it} tor-${it % 2 ? 'a' : 'b'} Switch 02:00:00:00:01:0${it % 2} Eth1/${it} uplink ..b........\n" }
		t << '@@end\n'
		return HostSnapshot.parse(t.toString())
	}

	def "scale: 16 hosts and 500 VMs build every screen's model quickly"() {
		given:
		Map inv = bigCluster()
		HostSnapshot s = bigSnapshot()
		Map<Long, Map> r = (inv.hosts as List<Map>).collectEntries { [(it.id as Long): [ok: true, readAt: NOW, snapshot: s]] }
		Topology.build(inv, r, NOW) // warm up

		when:
		long t0 = System.nanoTime()
		Map t = Topology.build(inv, r, NOW)
		long topoMs = (System.nanoTime() - t0).intdiv(1_000_000L)
		List<Long> ids = (inv.hosts as List<Map>).take(6).collect { it.id as Long }
		t0 = System.nanoTime()
		Map c = Compare.build(t, ids.collectEntries { Long id -> [(id): ports(inv, id, s)] }, ids)
		long cmpMs = (System.nanoTime() - t0).intdiv(1_000_000L)
		t0 = System.nanoTime()
		(inv.vms as List<Map>).take(50).each { Map v -> VmPath.build(t, v, ports(inv, v.hostId as Long, s)) }
		long vmMs = (System.nanoTime() - t0).intdiv(1_000_000L)
		String json = groovy.json.JsonOutput.toJson(t)
		println "scale: topology ${topoMs} ms, compare (6 hosts) ${cmpMs} ms, 50 VM paths ${vmMs} ms, topology JSON ${json.length().intdiv(1024)} KB"

		then:
		(t.hosts as List).size() == 16
		(t.hosts as List<Map>).sum { (it.vms as List).size() } == 500
		(t.lanes as List).size() == 42
		(t.hosts as List<Map>).every { (it.uplinks as List<Map>).every { u -> u.state == 'all' } }
		c.rows.size() > 10
		topoMs < 2_000
		cmpMs < 2_000
		vmMs < 2_000
		json.length() < 1_500_000
	}

	def "speeds read as people say them"() {
		expect:
		Compare.speed(10000) == '10 Gb'
		Compare.speed(2500) == '2.5 Gb'
		Compare.speed(100) == '100 Mb'
		Compare.speed(null) == null
	}

	def "lane names don't repeat a VLAN the network name already gives"() {
		expect:
		Topology.laneName([vlanId: 101, label: 'App (VLAN 101)']) == 'App (VLAN 101)'
		Topology.laneName([vlanId: 30, label: 'Live migration']) == 'VLAN 30 Live migration'
		Topology.laneName([vlanId: 10, label: 'VLAN 101 spare']) == 'VLAN 10 VLAN 101 spare'
		Topology.laneName([vlanId: null, label: 'Management']) == 'Management (untagged)'
	}
}
