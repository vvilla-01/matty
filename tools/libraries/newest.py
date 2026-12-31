#!/usr/bin/env python3
"""Lists the libraries a build uses that have a newer finished version.

It reads what Gradle says about one of the app's classpaths, or about the build tools, and asks Google's and
Maven Central's own indexes which versions there are. Alphas, betas and release candidates don't count.

    ./gradlew :app:dependencies --configuration releaseRuntimeClasspath > app.txt
    ./gradlew :app:dependencies --configuration debugUnitTestRuntimeClasspath > tests.txt
    ./gradlew buildEnvironment > tools.txt
    tools/libraries/newest.py app.txt tests.txt tools.txt
"""
import re
import sys
import urllib.error
import urllib.request
import xml.etree.ElementTree as ElementTree
from concurrent.futures import ThreadPoolExecutor

# Google's own, Google's copy of Maven Central, which doesn't mind many questions at once, and Maven Central.
PLACES = [
    "https://dl.google.com/dl/android/maven2/",
    "https://maven-central.storage-download.googleapis.com/maven2/",
    "https://repo1.maven.org/maven2/",
]
LINE = re.compile(r"[+\\]--- ([\w.\-]+):([\w.\-]+)(?::(?:\{[^}]*\}|([\w.\-]+)))?(?: -> ([\w.\-]+))?(?![\w.\-:])")
UNFINISHED = re.compile(r"alpha|beta|rc|dev|snapshot|eap|-m\d|-native", re.IGNORECASE)


def used(listing):
    """group:name and the version in use, of every library in what Gradle said."""
    found = {}
    for group, name, asked, given in LINE.findall(listing):
        if given or asked:
            found[f"{group}:{name}"] = given or asked
    return found


def flavor(version):
    """Guava comes twice under one name, for Android and for Java."""
    return version.rsplit("-", 1)[-1] if version.endswith(("-android", "-jre")) else ""


def numbers(version):
    return [int(n) for n in re.findall(r"\d+", version)]


def newest(library, version):
    """The newest finished version, or None where no place tells."""
    group, name = library.split(":")
    for place in PLACES:
        address = f"{place}{group.replace('.', '/')}/{name}/maven-metadata.xml"
        try:
            with urllib.request.urlopen(address, timeout=30) as answer:
                index = ElementTree.fromstring(answer.read())
        except urllib.error.HTTPError:
            continue
        finished = [v.text for v in index.iter("version")
                    if not UNFINISHED.search(v.text) and flavor(v.text) == flavor(version)]
        # A few old libraries counted in dates once, which look newer than they are.
        return max(finished, key=numbers, default=version)
    return None


def main():
    if len(sys.argv) < 2:
        sys.exit(__doc__)
    libraries = {}
    for path in sys.argv[1:]:
        with open(path, encoding="utf-8") as listing:
            for library, version in used(listing.read()).items():
                libraries.setdefault((library, version), []).append(path)
    with ThreadPoolExecutor(12) as pool:
        answers = pool.map(lambda key: newest(*key), libraries)
    for (library, version), answer in sorted(zip(libraries, answers)):
        if answer is None or numbers(answer) > numbers(version):
            print(f"{library}  {version} -> {answer or 'not found'}  ({', '.join(libraries[library, version])})")
    print(f"{len(libraries)} looked up")


if __name__ == "__main__":
    main()
