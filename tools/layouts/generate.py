#!/usr/bin/env python3
"""Regenerate keyboard tables from the pinned Unicode CLDR 43 keyboards.zip.
Run python3 tools/layouts/generate.py path/to/keyboards.zip from any directory.
The Android application loads only the checked-in tables, never downloads data.
"""
import hashlib
import json
from pathlib import Path
import re
import sys
import xml.etree.ElementTree as ET
import zipfile

HERE = Path(__file__).resolve().parent
MAIN = HERE.parents[1] / "android/keyboard/src/main"
URL = "https://unicode.org/Public/cldr/43/keyboards.zip"
SHA256 = "35112b0c0c604b3aba8366bdcfb3603c5aa89fb8624cb9eaa259557dfd9277b3"
ISO = [f"{row}{n:02}" for row, start, end in
       (("E",0,12),("D",1,12),("C",1,12),("B",0,11),("A",3,3))
       for n in range(start, end+1)]

def decode(text):
    text = re.sub(r"\\u\{([0-9A-Fa-f]+)\}", lambda m: chr(int(m[1],16)), text)
    if any(ord(c) < 32 or ord(c) == 127 for c in text):
        return ""
    return text

def quote(text):
    return json.dumps(text, ensure_ascii=False).replace("\u2028","\\u2028").replace("\u2029","\\u2029")

def layers(root, ident):
    maps = {}
    for layer in root.findall('keyMap'):
        values = {m.get('iso'):decode(m.get('to')) for m in layer.findall('map')}
        mod = layer.get('modifiers','').split(' ')[0]
        if mod.startswith('ctrl'):
            continue
        if mod == 'shift+caps?':
            maps['shift'] = maps['caps+shift'] = values
        elif mod.startswith('altR'):
            if '+shift' not in mod or 'shift?' in mod:
                maps['alt'] = values
            if '+shift' in mod:
                maps['altShift'] = values
        else:
            maps[mod] = values
        if layer.get('modifiers') == 'shift caps':
            maps['caps'] = values
            maps['caps+shift'] = maps['']
    maps.setdefault('caps',maps[''])
    maps.setdefault('caps+shift',maps['shift'])
    out = []
    for layer in ('','shift','caps','caps+shift','alt','altShift'):
        data = maps.get(layer,{})
        vals = [data.get(key,'') for key in ISO]
        if layer.startswith('alt') and vals[-1]==' ': vals[-1]=''
        if not any(vals): out.append(''); continue
        out.append('\t'.join(vals))
    # CLDR's simple two-key combinations. Non-Latin combining signs are
    # already present in the maps. Preserve the dev.4 literal Finnish accents.
    pairs = []
    if ident not in ('fi','sv'):
        for trans in root.findall('transforms/transform'):
            source = decode(trans.get('from'))
            result = decode(trans.get('to'))
            if len(source)==2 and len(result)==1:
                pairs.append(source+result)
    out.append(''.join(pairs))
    return out

def main():
    if len(sys.argv)!=2: raise SystemExit("Supply the local copy of "+URL)
    path=Path(sys.argv[1])
    if hashlib.sha256(path.read_bytes()).hexdigest()!=SHA256: raise SystemExit("CLDR archive mismatch")
    catalog = []
    vks={}
    for line in (HERE/'physical.txt').read_text().splitlines():
        if line.startswith('#') or not line: continue
        dll, ids, *diff = line.split()
        for i in ids.split(','): vks[i]=' '.join(diff)
    result = ['// Generated from Unicode CLDR 43 by tools/layouts/generate.py. See assets/licenses/Unicode-CLDR.txt.',
              'package eu.pulzargames.keyboard;', '', 'import java.util.List;', '',
              'final class LayoutData {', '    static void load(List<KeyboardLayout> out) {']
    with zipfile.ZipFile(path) as z:
        (MAIN/'assets/licenses/Unicode-CLDR.txt').write_bytes(z.read('LICENSE.txt'))
        sources = {}
        for file in z.namelist():
            if file.startswith('keyboards/windows/') and '-t-k0-windows' in file:
                source = Path(file).stem.replace('-t-k0-windows','')
                sources[source] = ET.fromstring(z.read(file))
        ids=set()
        badges=set()
        for line in (HERE/'layouts.tsv').read_text(encoding="utf-8").splitlines():
            if line.startswith('#') or not line: continue
            ident, tag, badge, name, alias = (line.split('\t')+['',''])[:5]
            assert ident not in ids and badge not in badges, line
            ids.add(ident)
            badges.add(badge)
            src=alias or ident
            root=sources[src]
            name=name or root.find('names/name').get('value')
            table=layers(root,ident)
            data=[ident,tag,badge,name,vks.get(ident,vks.get(src,''))]
            # Several ANSI drivers duplicate C12 on B00. Show B00 if it has an
            # independent character, a different VK assignment or an explicit use.
            unique_iso = any(fields[ISO.index('B00')] and fields[ISO.index('B00')] != fields[ISO.index('C12')]
                             for fields in (row.split('\t') for row in table[:6] if row))
            iso = unique_iso or ident in ('ja','pt-var') or 'ISO_102=' in data[4]
            assert all(len(row.split('\t')) == len(ISO) for row in table[:6] if row)
            assert all(ord(ch) <= 0xffff for ch in table[-1])  # three UTF-16 units per transform
            modifiers = []
            if table[4] or ident=='ja': modifiers.append("AltGr")
            if table[5] or ident=='ja': modifiers.append("Shift+AltGr")
            notes = {'zh': 'Pinyin · one syllable', 'zh-Hant': 'Pinyin · one syllable',
                     'ko': 'Two-set syllables', 'ja': 'Hiragana and katakana'}
            if ident != 'en':
                catalog.append((name, badge, tag, ', '.join(modifiers) or '—', notes.get(ident,
                         'Accent composition' if table[-1] else 'Direct')))
            result.append('        out.add(new KeyboardLayout('+', '.join(map(quote,data))+', '+str(iso).lower()+',')
            result.append('                '+',\n                '.join(map(quote,table))+'));')
    result.extend(['    }','}', ''])
    (MAIN/'java/eu/pulzargames/keyboard/LayoutData.java').write_text('\n'.join(result),encoding="utf-8")
    doc = ['# PC Keyboard layouts', '',
           f'US English is fixed. Choose one of these {len(catalog)} alternatives in **PC Keyboard → Alternate layout → Change**.',
           'Tap the language key to switch. Hold it to choose another layout while typing.',
           'Every layout includes Shift. Some locales share the same key map. The last column describes text mode.',
           '', '| Layout | Key | Locale | Additional symbol layers | Input |', '| --- | --- | --- | --- | --- |']
    doc.extend('| '+' | '.join(row)+' |' for row in sorted(catalog,key=lambda entry:entry[0].lower()))
    (HERE.parents[1]/'docs/KEYBOARDS.md').write_text('\n'.join(doc)+'\n',encoding='utf-8')
    print(f'{len(ids)-1} alternative keyboard profiles plus US')
if __name__ == '__main__': main()
