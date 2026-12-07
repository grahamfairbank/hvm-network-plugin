package io.github.grahamfairbank.hvmnetwork.parse

import groovy.transform.CompileStatic

/** networkctl list: every link with its type and operational state (used to cross-check the inventory). */
@CompileStatic
class LinkList {
	static List<Map<String, String>> parse(String text) {
		return Table.parse(text, 'IDX').findAll { it['LINK'] }.collect { Map<String, String> r ->
			[index: r['IDX'], name: r['LINK'], type: r['TYPE'], operational: r['OPERATIONAL'], setup: r['SETUP']] as Map<String, String>
		}
	}
}
