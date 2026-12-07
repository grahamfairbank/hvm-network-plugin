#!/usr/bin/env python3
"""Masks a raw host capture for use as a test fixture, the same way as the handoff fixtures:
MAC addresses -> 02:00:00:00:00:xx (all-zero, broadcast and multicast addresses are kept), IPv4 -> 192.0.2.x, IPv6 -> fe80::x, peer host names -> peer-1, peer-2...
Each distinct value gets one number, in order of first appearance, so the structure (which neighbor is which)
survives. Interface names, versions and all structure are kept.

  tools/mask-fixture.py RAW OUT [--host-pattern REGEX]...   (default pattern: hvm\\d+ and any *.lab / *.local name)

Prints the replacements made (to stderr) so they can be checked. Never commit the raw file.
"""
import argparse, re, sys

MAC = re.compile(r'\b(?:[0-9A-Fa-f]{2}:){5}[0-9A-Fa-f]{2}\b')
IPV4 = re.compile(r'\b(?:25[0-5]|2[0-4]\d|1?\d?\d)(?:\.(?:25[0-5]|2[0-4]\d|1?\d?\d)){3}\b')
# Full form (8 groups) or any form with '::'. Not 3 groups such as a time of day (04:26:38).
IPV6 = re.compile(r'(?<![\w:])(?:(?:[0-9A-Fa-f]{1,4}:){7}[0-9A-Fa-f]{1,4}|(?:[0-9A-Fa-f]{1,4}:){0,6}[0-9A-Fa-f]{0,4}::(?:[0-9A-Fa-f]{1,4}:){0,6}[0-9A-Fa-f]{1,4})(?![\w:])')

def keep_mac(mac):
    """All-zero ("no partner"), broadcast and multicast addresses (LLDP, CDP, STP) identify nothing: keep them."""
    return mac == '00:00:00:00:00:00' or int(mac[:2], 16) & 1 == 1

def main():
    ap = argparse.ArgumentParser()
    ap.add_argument('raw'); ap.add_argument('out')
    ap.add_argument('--host-pattern', action='append', default=[])
    a = ap.parse_args()
    text = open(a.raw, encoding='utf-8').read()
    maps = {}
    def sub(kind, pattern, fmt, s):
        # Keeps fixed-width tables aligned: when a value is followed by padding (2+ spaces), the padding is
        # shortened or lengthened so the next column still starts where it did.
        m = maps.setdefault(kind, {})
        out, last = [], 0
        for x in pattern.finditer(s):
            v = x.group(0)
            key = v.lower()
            if kind == 'mac' and keep_mac(key):
                continue
            if key not in m:
                m[key] = fmt(len(m) + 1)
            new = m[key]
            out.append(s[last:x.start()]); out.append(new)
            last = x.end()
            pad = len(s[last:]) - len(s[last:].lstrip(' '))
            d = len(new) - len(v)
            if pad >= 2 and d != 0 and pad - d >= 1:
                out.append(' ' * (pad - d)); last += pad
        out.append(s[last:])
        return ''.join(out)
    hosts = [re.compile(p) for p in (a.host_pattern or [r'\bhvm\d+\b', r'\b[\w-]+\.(?:home\.)?lab\b', r'\b[\w-]+\.local\b'])]
    for h in hosts:
        text = sub('host', h, lambda n: f'peer-{n}', text)
    text = sub('mac', MAC, lambda n: f'02:00:00:00:00:{n:02x}', text)
    text = sub('ipv6', IPV6, lambda n: f'fe80::{n:x}', text)
    text = sub('ipv4', IPV4, lambda n: f'192.0.2.{n}', text)
    # Version strings like 7.0.0-31 can look like IPv4 only with four dotted parts; check what changed.
    open(a.out, 'w', encoding='utf-8').write(text)
    for kind, m in maps.items():
        for k, v in m.items():
            print(f'{kind}: {k} -> {v}', file=sys.stderr)

if __name__ == '__main__':
    main()
