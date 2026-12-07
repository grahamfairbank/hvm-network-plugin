package io.github.grahamfairbank.hvmnetwork.parse

import io.github.grahamfairbank.hvmnetwork.Fixtures
import spock.lang.Specification

import static io.github.grahamfairbank.hvmnetwork.Fixtures.A
import static io.github.grahamfairbank.hvmnetwork.Fixtures.B
import static io.github.grahamfairbank.hvmnetwork.Fixtures.text

/** Parsers against the real (masked) captures in src/test/resources/fixtures. */
class ParsersSpec extends Specification {

	// ---- bond ---------------------------------------------------------------------------------------

	def "host B bond0: active-backup, active member ens1f0np0, two members, no failures"() {
		when:
		def b = BondStatus.parse(text(B, 'proc-net-bonding-bond0.txt'))

		then:
		b.modeCode == 'active-backup'
		b.mode == 'fault-tolerance (active-backup)'
		b.activeMember == 'ens1f0np0'
		b.primary == null
		b.miiStatus == 'up'
		b.pollingMs == 0
		b.members*.name == ['ens1f0np0', 'eno5np0']
		b.members*.speedMbps == [10000, 10000]
		b.members*.failureCount == [0, 0]
		b.members*.duplex == ['full', 'full']
		b.partnerMac == null
		b.toMap().failureCount == 0
	}

	def "an LACP bond gives the partner MAC and each member's aggregator, not the partner's"() {
		given:
		String lacp = '''Ethernet Channel Bonding Driver: v6.8.0

Bonding Mode: IEEE 802.3ad Dynamic link aggregation
Transmit Hash Policy: layer3+4 (1)
MII Status: up
MII Polling Interval (ms): 100

802.3ad info
LACP active: on
Aggregator selection policy (ad_select): stable
Active Aggregator Info:
	Aggregator ID: 1
	Number of ports: 2
	Partner Mac Address: 02:00:00:00:00:aa

Slave Interface: ens1f0
MII Status: up
Speed: 25000 Mbps
Duplex: full
Link Failure Count: 3
Permanent HW addr: 02:00:00:00:00:01
Aggregator ID: 1
details partner lacp pdu:
    system mac address: 02:00:00:00:00:aa
    Aggregator ID: 9

Slave Interface: ens1f1
MII Status: down
Speed: Unknown
Duplex: Unknown
Link Failure Count: 1
Aggregator ID: 2
'''
		when:
		def b = BondStatus.parse(lacp)

		then:
		b.modeCode == '802.3ad'
		b.partnerMac == '02:00:00:00:00:aa'
		b.activeMember == null
		b.members*.aggregatorId == ['1', '2']
		b.members*.speedMbps == [25000, null]
		b.toMap().failureCount == 4
	}

	// ---- ethtool ------------------------------------------------------------------------------------

	def "host B driver: i40e, firmware 11.1.7"() {
		when:
		def d = DriverInfo.parse(text(B, 'ethtool-i.txt'))

		then:
		d.driver == 'i40e'
		d.version == '6.8.0-117-generic'
		d.firmware == '11.1.7'
	}

	def "host B firmware flags: the adapter firmware LLDP agent is on (disable-fw-lldp off, the default)"() {
		when:
		def p = PrivateFlags.parse(text(B, 'ethtool-show-priv-flags.txt'))

		then:
		p.flags.size() == 14
		p.flags['disable-fw-lldp'] == false
		p.flags['flow-director-atr'] == true
		p.flags.containsKey('vf-true-promisc-support')
		p.firmwareLldpAgentOn() == true
	}

	def "firmware LLDP agent: off when disable-fw-lldp is on, unknown on adapters without the flag"() {
		expect:
		PrivateFlags.parse('disable-fw-lldp : on').firmwareLldpAgentOn() == false
		PrivateFlags.parse('fw-lldp-agent : off').firmwareLldpAgentOn() == false
		PrivateFlags.parse('Private flags for eth0:\n').firmwareLldpAgentOn() == null
	}

	def "host B cable: passive copper direct-attach cable (first 12 lines of the readout)"() {
		when:
		def m = ModuleInfo.parse(text(B, 'ethtool-m-head12.txt'))

		then:
		m.identifier == 'SFP'
		m.connector == 'Copper pigtail'
		m.transceiverTypes.contains('Passive Cable')
		m.bitRate == '10300MBd'
		m.cableType == 'Passive copper direct-attach cable'
	}

	def "an optic readout gives form factor, type, vendor, part number and length"() {
		given:
		String sr = '''	Identifier                                : 0x03 (SFP)
	Connector                                 : 0x07 (LC)
	Transceiver type                          : 10G Ethernet: 10G Base-SR
	Length (OM3 50um)                         : 300m
	Vendor name                               : ACME
	Vendor PN                                 : SFP-10G-SR
	Vendor SN                                 : XYZ123
'''
		when:
		def m = ModuleInfo.parse(sr)

		then:
		m.cableType == 'SFP optic, 10GBASE-SR'
		m.vendor == 'ACME'
		m.partNumber == 'SFP-10G-SR'
		m.lengthOm3M == 300
		!m.toMap().containsKey('serial')
	}

	def "active cables: copper pigtail is active copper, otherwise an active optical cable"() {
		expect:
		ModuleInfo.parse('Connector : 0x21 (Copper pigtail)\nTransceiver type : Active Cable').cableType == 'Active copper direct-attach cable'
		ModuleInfo.parse('Connector : 0x23 (No separable connector)\nTransceiver type : Active Cable').cableType == 'Active optical cable'
		ModuleInfo.parse('Identifier : 0x11 (QSFP28)\nConnector : 0x0c (MPO Parallel Optic)\nTransceiver type : 100G Ethernet: 100GBASE-SR4').cableType == 'QSFP28 optic, 100GBASE-SR4'
	}

	def "a bond mode with a suffix is still recognized"() {
		expect:
		BondStatus.parse('Bonding Mode: fault-tolerance (active-backup) (fail_over_mac active)').modeCode == 'active-backup'
	}

	def "an indented header (IDX past 999) still parses"() {
		expect:
		def l = LinkList.parse('  IDX LINK  TYPE  OPERATIONAL SETUP\n  999 vnet8 ether enslaved    unmanaged\n 1000 vnet9 ether enslaved    unmanaged\n')
		l*.name == ['vnet8', 'vnet9']
		l*.index == ['999', '1000']
		l*.setup == ['unmanaged', 'unmanaged']
	}

	def "link state: an unreadable operstate keeps the speed"() {
		expect:
		LinkState.parse('ens1  10000 Mb')[0].state == 'unknown'
		LinkState.parse('ens1  10000 Mb')[0].speedMbps == 10000
	}

	def "LLDP daemon: a warning line before the JSON is skipped; output that is not JSON is unreadable, not 'no neighbors'"() {
		expect:
		LldpDaemon.parse('lldpcli: warning: something\n{"lldp":[{"interface":[]}]}').isEmpty()

		when:
		LldpDaemon.parse('sh: lldpcli: not found')

		then:
		thrown(LldpDaemon.UnreadableOutput)
	}

	def "port light: host A's virtual NIC refuses it"() {
		expect:
		!Identify.supported(text(A, 'ethtool-identify.txt'), 94)
		Identify.supported('', 0)
	}

	// ---- LLDP daemon --------------------------------------------------------------------------------

	def "host A LLDP daemon, json shape (handoff sample): three neighbors, two on ens34"() {
		when:
		def n = LldpDaemon.parse(text(A, 'lldpcli-json-show-neighbors.json'))

		then:
		n*.port == ['ens34', 'ens34', 'ens35']
		n*.systemName as Set == ['peer-1', 'peer-2'] as Set
		n.every { it.source == 'lldp-daemon' && it.protocol == 'LLDP' }
		n[0].chassisIdType == 'mac'
		n[0].mgmtAddresses == ['192.0.2.1', 'fe80::1']
		n[0].capabilities == ['Bridge', 'Router']
		n[0].portDescription == 'ens34'
		n[0].ttlSeconds == 120
		n[0].age == '20 days, 18:51:26'
	}

	def "host A LLDP daemon, json0 shape (the plugin's own command, captured Dec 7, 2026): same three neighbors"() {
		when:
		def n = LldpDaemon.parse(text(A, 'lldpcli-json0-show-neighbors.json'))

		then:
		n*.port == ['ens34', 'ens34', 'ens35']
		n*.systemName as Set == ['peer-1', 'peer-2'] as Set
		n.every { it.chassisIdType == 'mac' && it.chassisId ==~ /02:00:00:00:00:\p{XDigit}{2}/ }
		n.every { it.capabilities == ['Bridge', 'Router'] }
		n.every { it.mgmtAddresses.size() == 2 && it.mgmtAddresses[0].startsWith('192.0.2.') }
		n.every { it.ttlSeconds == 120 }
		n.every { it.systemDescription.startsWith('Ubuntu 26.04.1 LTS') }
	}

	def "json and json0 samples agree on the neighbors per port"() {
		expect:
		def j = LldpDaemon.parse(text(A, 'lldpcli-json-show-neighbors.json')).collect { [it.port, it.portDescription] }
		def j0 = LldpDaemon.parse(text(A, 'lldpcli-json0-show-neighbors.json')).collect { [it.port, it.portDescription] }
		j == j0
	}

	def "json0 with one neighbor and VLANs; empty daemon output"() {
		given:
		String one = '{"lldp":[{"interface":[{"name":"ens1f0np0","via":"LLDP","rid":"1","age":"0 day, 00:01:02",' +
			'"chassis":[{"id":[{"type":"mac","value":"02:00:00:00:00:10"}],"name":[{"value":"switch-1"}],"capability":[{"type":"Bridge","enabled":true},{"type":"Router","enabled":false}]}],' +
			'"port":[{"id":[{"type":"ifname","value":"Ethernet1/12"}],"descr":[{"value":"to host b"}],"ttl":[{"value":"120"}]}],' +
			'"vlan":[{"vlan-id":"100","pvid":true,"value":"v100"},{"vlan-id":"200","pvid":false}]}]}]}'

		when:
		def n = LldpDaemon.parse(one)

		then:
		n.size() == 1
		n[0].systemName == 'switch-1'
		n[0].portId == 'Ethernet1/12'
		n[0].portIdType == 'ifname'
		n[0].capabilities == ['Bridge']
		n[0].vlans == [100, 200]
		n[0].pvid == 100

		expect:
		LldpDaemon.parse('{"lldp":[{"interface":[]}]}').isEmpty()
		LldpDaemon.parse('{"lldp":{}}').isEmpty()
		LldpDaemon.parse('').isEmpty()
	}

	// ---- built-in listener --------------------------------------------------------------------------

	def "host A listener (narrow terminal, truncated descriptions): three neighbors"() {
		when:
		String t = text(A, 'networkctl-lldp.txt')
		def n = Listener.parse(t)

		then:
		n*.port == ['ens34', 'ens34', 'ens35']
		n*.systemName == ['peer-1', 'peer-2', 'peer-1']
		n*.chassisId == ['02:00:00:00:00:02', '02:00:00:00:00:01', '02:00:00:00:00:02']
		n*.portId == ['02:00:00:00:00:02', '02:00:00:00:00:01', '02:00:00:00:00:03']
		n*.portDescription == ['ens34', 'ens34', 'ens35']
		n.every { it.capabilities == ['Bridge', 'Router'] && it.source == 'listener' }
		Listener.listedCount(t) == 3
	}

	def "host A listener, wide output as the plugin gets it over a non-terminal connection"() {
		when:
		String t = text(A, 'networkctl-lldp-wide.txt')
		def n = Listener.parse(t)

		then:
		n*.port == ['ens34', 'ens34', 'ens35']
		n.every { it.systemDescription.endsWith('x86_64') }
		n.every { it.chassisId ==~ /02:00:00:00:00:\p{XDigit}{2}/ }
		Listener.listedCount(t) == 3
	}

	def "host B listener (older systemd, other column order): nothing heard"() {
		expect:
		Listener.parse(text(B, 'networkctl-lldp.txt')).isEmpty()
		Listener.listedCount(text(B, 'networkctl-lldp.txt')) == 0
	}

	// ---- networkctl list ----------------------------------------------------------------------------

	def "host A links: hvmbr bridges, ports enslaved, ens38 off"() {
		when:
		def l = LinkList.parse(text(A, 'networkctl-list.txt'))

		then:
		l*.name == ['lo', 'ens34', 'ens35', 'ens38', 'hvmbr0', 'hvmbr2', 'vnet0']
		l.find { it.name == 'hvmbr0' }.type == 'bridge'
		l.find { it.name == 'ens38' }.operational == 'off'
		l.find { it.name == 'ens34' }.operational == 'enslaved'
	}

	def "host B links: bond0, OVS, onboard ports off"() {
		when:
		def l = LinkList.parse(text(B, 'networkctl-list.txt'))

		then:
		l.size() == 20
		l.find { it.name == 'bond0' }.type == 'bond'
		l.find { it.name == 'bond0' }.operational == 'carrier'
		l.findAll { it.name ==~ /eno[1-4]/ }*.operational.every { it == 'off' }
		l.find { it.name == 'democompute' }.setup == 'unmanaged'
	}

	// ---- capture ------------------------------------------------------------------------------------

	def "host B capture: nothing heard on the port"() {
		when:
		def c = Capture.parse(text(B, 'tcpdump-lldp-nothing-heard.txt'), 124)

		then:
		c.captured == 0
		c.receivedByFilter == 6
		!c.heard()
		c.timedOut
	}

	def "a capture that heard one frame"() {
		expect:
		Capture.parse('1 packet captured\n1 packet received by filter\n0 packets dropped by kernel', 0).heard()
	}
}
