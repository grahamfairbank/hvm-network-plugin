package io.github.grahamfairbank.hvmnetwork.parse

import groovy.transform.CompileStatic

/** "key: value" output (ethtool -i, ethtool --show-priv-flags, ethtool -m). Keys keep their order; repeats are kept. */
@CompileStatic
class KeyValue {
	static List<List<String>> pairs(String text) {
		List<List<String>> out = []
		(text ?: '').readLines().each { String line ->
			int c = line.indexOf(':')
			if (c <= 0) return
			out << [line.substring(0, c).trim(), line.substring(c + 1).trim()]
		}
		return out
	}

	/** First value per key. */
	static Map<String, String> first(String text) {
		Map<String, String> m = new LinkedHashMap<>()
		pairs(text).each { List<String> p -> if (!m.containsKey(p[0])) m.put(p[0], p[1]) }
		return m
	}
}
