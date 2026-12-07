package io.github.grahamfairbank.hvmnetwork.parse

import groovy.transform.CompileStatic

/**
 * Fixed-width tables as systemd tools print them (networkctl list, networkctl lldp): each value starts in its header's
 * column. Column order differs between systemd versions, so columns are found by name, not position. Cells that
 * overflow into the next column are not expected (systemd truncates them with "…").
 */
@CompileStatic
class Table {
	static List<Map<String, String>> parse(String text, String firstHeader) {
		List<String> lines = (text ?: '').readLines()
		// Match on the trimmed line: a right-aligned first column (IDX past 999) indents the header.
		int h = lines.findIndexOf { String l -> String t = l.trim(); t.startsWith(firstHeader + ' ') || t == firstHeader }
		if (h < 0) return []
		String header = lines[h]
		List<String> names = []
		List<Integer> starts = []
		def m = header =~ /\S+/
		while (m.find()) { names << m.group(); starts << m.start() }
		// The first column may be right-aligned (IDX): it starts at the beginning of the line.
		if (starts) starts[0] = 0
		List<Map<String, String>> rows = []
		for (int i = h + 1; i < lines.size(); i++) {
			String line = lines[i]
			if (!line.trim()) break
			Map<String, String> row = new LinkedHashMap<>()
			for (int c = 0; c < names.size(); c++) {
				int from = Math.min(starts[c], line.length())
				int to = c + 1 < names.size() ? Math.min(starts[c + 1], line.length()) : line.length()
				row.put(names[c], line.substring(from, Math.max(from, to)).trim())
			}
			rows << row
		}
		return rows
	}
}
