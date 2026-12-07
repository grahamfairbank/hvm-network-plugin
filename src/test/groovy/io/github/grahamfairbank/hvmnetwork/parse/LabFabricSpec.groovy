package io.github.grahamfairbank.hvmnetwork.parse

import spock.lang.Specification

import static io.github.grahamfairbank.hvmnetwork.Fixtures.C
import static io.github.grahamfairbank.hvmnetwork.Fixtures.text

/**
 * Samples from the lab's production-like fabric (captured Dec 7, 2026, masked): Morpheus 9.1 virtual switches with an
 * active-backup bond across two leaf switches and an LACP bond to one leaf, and leaves that announce themselves over
 * LLDP (both) and CDPv2 (leaf-b). In this nested lab the hypervisor below drops LACP frames, so the LACP bond never
 * negotiates: a real-world fault the plugin must show.
 */
class LabFabricSpec extends Specification {

	def "active-backup bond (Morpheus vs-data): active member ens40, both members up"() {
		when:
		def b = BondStatus.parse(text(C, 'proc-net-bonding-active-backup.txt'))

		then:
		b.modeCode == 'active-backup'
		b.activeMember == 'ens40'
		b.members*.name == ['ens40', 'ens39']
		b.members.every { it.miiStatus == 'up' && it.speedMbps == 10000 }
		b.lacpNegotiated() == null
	}

	def "LACP bond (Morpheus vs-nfs) with no partner: not negotiated, members in separate aggregators"() {
		when:
		def b = BondStatus.parse(text(C, 'proc-net-bonding-8023ad-no-partner.txt'))

		then:
		b.modeCode == '802.3ad'
		b.partnerMac == '00:00:00:00:00:00'
		b.members*.name as Set == ['ens41', 'ens42'] as Set
		(b.members*.aggregatorId as Set).size() == 2
		b.lacpNegotiated() == false
		b.toMap().lacpNegotiated == false
	}

	def "LACP negotiated: a partner and one aggregator"() {
		given:
		String ok = '''Bonding Mode: IEEE 802.3ad Dynamic link aggregation
Active Aggregator Info:
	Aggregator ID: 1
	Partner Mac Address: 02:00:00:00:00:aa

Slave Interface: ens41
MII Status: up
Aggregator ID: 1

Slave Interface: ens42
MII Status: up
Aggregator ID: 1
'''
		expect:
		BondStatus.parse(ok).lacpNegotiated() == true
	}

	def "LLDP daemon (json0): each bond member names its leaf switch and port"() {
		when:
		def n = LldpDaemon.parse(text(C, 'lldpcli-json0-show-neighbors.json'))
		def byPort = n.groupBy { it.port }

		then:
		n.size() == 7
		byPort.ens39*.systemName == ['leaf-a']
		byPort.ens39*.portId == ['swp1']
		byPort.ens40*.systemName == ['leaf-b']
		byPort.ens40*.portId == ['swp1']
		byPort.ens41*.portId == ['swp3']
		byPort.ens42*.portId == ['swp4']
		byPort.ens42[0].portDescription.endsWith('vs-nfs po3')
		byPort.ens34.size() == 2
	}

	def "listener (networkctl lldp) agrees with the daemon on the leaf ports"() {
		when:
		def n = Listener.parse(text(C, 'networkctl-lldp.txt'))

		then:
		n.size() == 7
		Listener.listedCount(text(C, 'networkctl-lldp.txt')) == 7
		n.find { it.port == 'ens40' }.systemName == 'leaf-b'
		n.find { it.port == 'ens41' }.portId == 'swp3'
		n.find { it.port == 'ens39' }.capabilities.contains('Bridge')
	}

	def "captures: CDPv2 heard from leaf-b, LLDP heard from leaf-a"() {
		when:
		def cdp = Capture.parse(text(C, 'tcpdump-cdp-capture.txt'), 0)
		def lldp = Capture.parse(text(C, 'tcpdump-lldp-capture.txt'), 0)

		then:
		cdp.heard()
		text(C, 'tcpdump-cdp-capture.txt').contains("Device-ID (0x01), value length: 6 bytes: 'leaf-b'")
		lldp.heard()
		!cdp.timedOut
	}
}
