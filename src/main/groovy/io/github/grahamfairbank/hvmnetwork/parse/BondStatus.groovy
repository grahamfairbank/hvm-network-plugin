package io.github.grahamfairbank.hvmnetwork.parse

import groovy.transform.CompileStatic

/** Parses /proc/net/bonding/<bond> (bonding driver status). Works for every mode; LACP fields are read when present. */
@CompileStatic
class BondStatus {
	String mode
	/** Short mode name as used by ip-link and the kernel docs: active-backup, 802.3ad, balance-rr ... */
	String modeCode
	String activeMember
	String primary
	String miiStatus
	Integer pollingMs
	List<Member> members = []
	/** 802.3ad only: the partner (switch) system MAC the bond aggregates with; null otherwise. */
	String partnerMac

	static class Member {
		String name
		String miiStatus
		Integer speedMbps
		String duplex
		Integer failureCount
		String permanentMac
		/** 802.3ad only. */
		String aggregatorId
		Map toMap() { [name: name, miiStatus: miiStatus, speedMbps: speedMbps, duplex: duplex, failureCount: failureCount, permanentMac: permanentMac, aggregatorId: aggregatorId] }
	}

	static final Map<String, String> MODE_CODES = [
		'load balancing (round-robin)': 'balance-rr',
		'fault-tolerance (active-backup)': 'active-backup',
		'load balancing (xor)': 'balance-xor',
		'fault-tolerance (broadcast)': 'broadcast',
		'IEEE 802.3ad Dynamic link aggregation': '802.3ad',
		'transmit load balancing': 'balance-tlb',
		'adaptive load balancing': 'balance-alb',
	]

	static BondStatus parse(String text) {
		BondStatus b = new BondStatus()
		Member cur = null
		boolean inPartner = false
		(text ?: '').readLines().each { String line ->
			int c = line.indexOf(':')
			if (c < 0) return
			String k = line.substring(0, c).trim()
			String v = line.substring(c + 1).trim()
			if (k == 'Slave Interface') {
				cur = new Member(name: v)
				b.members << cur
				inPartner = false
				return
			}
			if (cur == null) {
				switch (k) {
					case 'Bonding Mode':
						// Match by prefix: a suffix such as "(fail_over_mac active)" can follow the mode.
						b.mode = v
						b.modeCode = MODE_CODES.find { String name, String code -> v.startsWith(name) }?.value ?: v
						break
					case 'Currently Active Slave': b.activeMember = v == 'None' ? null : v; break
					case 'Primary Slave': b.primary = v == 'None' ? null : v; break
					case 'MII Status': b.miiStatus = v; break
					case 'MII Polling Interval (ms)': b.pollingMs = num(v); break
					case 'Partner Mac Address': if (b.partnerMac == null) b.partnerMac = v; break
				}
			} else {
				if (line.trim().startsWith('details partner lacp pdu')) inPartner = true
				switch (k) {
					case 'MII Status': cur.miiStatus = v; break
					case 'Speed': cur.speedMbps = num(v.replace('Mbps', '').trim()); break
					case 'Duplex': cur.duplex = v; break
					case 'Link Failure Count': cur.failureCount = num(v); break
					case 'Permanent HW addr': cur.permanentMac = v; break
					case 'Aggregator ID': if (!inPartner) cur.aggregatorId = v; break
				}
			}
		}
		return b
	}

	static Integer num(String v) {
		return v ==~ /\d{1,9}/ ? Integer.valueOf(v) : null
	}

	/**
	 * For an LACP (802.3ad) bond: whether LACP negotiated with the switch. False when no partner answered (partner MAC
	 * all zeros) or when the members ended up in different aggregators (each link on its own, as when the switch side
	 * is not a port-channel or drops LACP frames). Null for other bond modes or when the output doesn't say.
	 */
	Boolean lacpNegotiated() {
		if (modeCode != '802.3ad') return null
		if (partnerMac == null && members.every { it.aggregatorId == null }) return null
		if (partnerMac == '00:00:00:00:00:00') return false
		Set<String> aggs = members.collect { it.aggregatorId }.findAll { it != null } as Set<String>
		return aggs.size() <= 1
	}

	Map toMap() {
		[mode: mode, modeCode: modeCode, activeMember: activeMember, primary: primary, miiStatus: miiStatus,
		 pollingMs: pollingMs, partnerMac: partnerMac, lacpNegotiated: lacpNegotiated(), members: members.collect { it.toMap() },
		 failureCount: members.collect { it.failureCount ?: 0 }.sum(0)]
	}
}
