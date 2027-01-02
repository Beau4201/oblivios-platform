"""Leaves out the test methods that the host cannot build, and prints how many.

These are the JUnitParams methods, the methods with parameters and those that use the effect presets, which the
framework jar of the local tree lacks.
"""
import re
import sys

for path in sys.argv[1:]:
    parts = re.split(r'(?m)(?=^    @Test\b)', open(path).read())
    out, cut = [parts[0]], 0
    for part in parts[1:]:
        end = re.search(r'(?m)^    }\n', part).end()
        body, rest = part[:end], part[end:]
        if ('@Parameters' in body or 'VibrationEffect.Preset' in body
                or re.search(r'(?m)^    public void \w+\([^)]', body)):
            cut += 1
            out.append(rest)
        else:
            out.append(part)
    open(path, 'w').write(''.join(out))
    print('left out', cut, path.split('/')[-1])
