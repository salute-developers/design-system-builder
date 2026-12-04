"""Check the reflected OSR factory ABI in each target IDE before Plugin Verifier."""
import argparse
from pathlib import Path
import subprocess
import zipfile

LEGACY = 'com.intellij.ui.jcef.CefOsrBrowserFactory'
CURRENT = 'com.intellij.ui.jcef.JBCefBrowserBase'
DESCRIPTOR = ('(Lcom/intellij/ui/jcef/JBCefOSRHandlerFactory;Lorg/cef/CefClient;Ljava/lang/String;'
              'Lorg/cef/browser/CefRequestContext;Lorg/cef/browser/CefBrowser;Ljava/awt/Point;'
              'ZLorg/cef/CefBrowserSettings;)Lorg/cef/browser/CefBrowser;')


def factory(ide):
    home = next((p for p in (ide, ide / 'Contents', ide / 'Android Studio.app/Contents', ide / 'android-studio')
                 if (p / 'lib').is_dir()), None)
    if home is None:
        raise ValueError('IDE lib directory not found: ' + str(ide))
    found = {}
    for jar in sorted((home / 'lib').glob('*.jar')):
        with zipfile.ZipFile(jar) as archive:
            for name in (LEGACY, CURRENT):
                if name.replace('.', '/') + '.class' in archive.namelist():
                    found.setdefault(name, jar)
    owner = LEGACY if LEGACY in found else CURRENT
    if owner not in found:
        raise ValueError('IDE provides neither supported OSR factory: ' + str(ide))
    return owner, found[owner]


def check(ide, javap):
    owner, jar = factory(ide)
    result = subprocess.run([str(javap), '-p', '-s', '-classpath', str(jar), owner],
                            check=True, text=True, capture_output=True)
    lines = result.stdout.splitlines()
    valid = any(' createOsrBrowser(' in line and index + 1 < len(lines)
                and lines[index + 1].strip() == 'descriptor: ' + DESCRIPTOR
                and (('public' in line.split()) if owner == LEGACY else ('static' in line.split()))
                for index, line in enumerate(lines))
    if owner == LEGACY:
        valid = valid and any('static' in line.split() and 'public' in line.split() and ' getInstance()' in line for line in lines)
    if not valid:
        raise ValueError('Unsupported OSR factory signature: ' + owner + ' in ' + str(ide))
    print('OSR factory ABI OK: ' + owner + ' in ' + str(ide))


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--ide', type=Path, required=True)
    parser.add_argument('--javap', type=Path, required=True)
    args = parser.parse_args()
    try:
        check(args.ide, args.javap)
    except (ValueError, OSError, subprocess.CalledProcessError, zipfile.BadZipFile) as error:
        parser.exit(1, str(error) + '\n')
