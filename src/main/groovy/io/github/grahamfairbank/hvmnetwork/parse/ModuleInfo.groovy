package io.github.grahamfairbank.hvmnetwork.parse

import groovy.transform.CompileStatic

/**
 * ethtool -m <port>: the cable or optic module readout. Gives a plain description such as "Passive copper
 * direct-attach cable" or "SFP+ optic, 10GBASE-SR", plus vendor, part number and length when the readout has them.
 */
@CompileStatic
class ModuleInfo {
	String identifier
	String connector
	List<String> transceiverTypes = []
	String vendor
	String partNumber
	Integer lengthCopperM
	Integer lengthOm3M
	String bitRate
	/** Plain-language cable type, or null when the readout says too little. */
	String cableType

	static ModuleInfo parse(String text) {
		ModuleInfo m = new ModuleInfo()
		KeyValue.pairs(text).each { List<String> kv ->
			String k = kv[0], v = kv[1]
			switch (k) {
				case 'Identifier': m.identifier = paren(v); break
				case 'Connector': m.connector = paren(v); break
				case 'Transceiver type': m.transceiverTypes << v; break
				case 'Vendor name': m.vendor = v ?: null; break
				case 'Vendor PN': m.partNumber = v ?: null; break
				case 'BR, Nominal': m.bitRate = v; break
				case 'Length (Copper)': m.lengthCopperM = meters(v); break
				case 'Length (OM3)':
				case 'Length (OM3 50um)': m.lengthOm3M = meters(v); break
			}
		}
		m.cableType = describe(m)
		return m
	}

	/** "0x21 (Copper pigtail)" -> "Copper pigtail". */
	static String paren(String v) {
		def mt = v =~ /\((.+)\)\s*$/
		return mt.find() ? mt.group(1) : v
	}

	static Integer meters(String v) {
		def mt = v =~ /^(\d+)\s*m$/
		return mt.find() ? Integer.valueOf(mt.group(1)) : null
	}

	static String describe(ModuleInfo m) {
		String types = m.transceiverTypes.join(' | ').toLowerCase()
		String conn = (m.connector ?: '').toLowerCase()
		if (types.contains('passive cable') || (conn.contains('copper pigtail') && types.contains('passive')))
			return 'Passive copper direct-attach cable'
		if (types.contains('active cable') || types.contains('active'))
			return conn.contains('copper pigtail') ? 'Active copper direct-attach cable' : 'Active optical cable'
		if (conn.contains('copper pigtail')) return 'Copper direct-attach cable'
		// ethtool spells it "10G Ethernet: 10G Base-SR" or "25GBASE-SR"; normalize to 10GBASE-SR.
		String base = null
		for (String t : m.transceiverTypes) {
			def mt = t =~ /(?i)(\d+G)\s?BASE-([A-Z0-9]+)/
			if (mt.find()) { base = "${mt.group(1).toUpperCase()}BASE-${mt.group(2).toUpperCase()}".toString(); break }
		}
		String form = m.identifier ? m.identifier.replaceAll(/\s.*/, '') : 'Module'
		if (conn.contains('lc') || conn.contains('mpo') || types.contains('base-sr') || types.contains('base-lr'))
			return "${form} optic${base ? ', ' + base : ''}".toString()
		if (conn.contains('rj45')) return "${form} copper RJ45 module".toString()
		return null
	}

	Map toMap() {
		[identifier: identifier, connector: connector, transceiverTypes: transceiverTypes, vendor: vendor,
		 partNumber: partNumber, lengthCopperM: lengthCopperM, lengthOm3M: lengthOm3M, bitRate: bitRate, cableType: cableType]
	}
}
