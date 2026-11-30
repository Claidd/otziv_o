"""Guard the Maven repository caches of CI: one key per job, saved only by a job that resolved everything.

setup-java keys the cache by the hash of the dependency files (`**/pom.xml` unless told otherwise) and writes a key
once, from the first job that finishes after a miss. While every job shared the default key, the job that only prints
the Maven version finished first and saved an almost empty repository: from 2026-11-06 each test shard downloaded the
whole dependency set on every run, and on 2026-11-30 Maven Central answered three releases in a row with HTTP 429.
"""
from pathlib import Path
import re
import unittest

ROOT = Path(__file__).resolve().parents[3]
WORKFLOWS = ROOT / '.github' / 'workflows'
JOB = re.compile(r'^  ([a-z][a-z0-9-]*):\n.*?(?=^  [a-z][a-z0-9-]*:\n|\Z)', re.M | re.S)
# Started by hand to publish reviewed images; it is not part of a release run and keeps the default key to itself.
MANUAL_ONLY = {('quality-gates.yml', 'reviewed-image-publication')}


def jobs():
    """Yields (workflow, job, steps) for every job of every workflow."""
    for workflow in sorted(WORKFLOWS.glob('*.yml')):
        text = workflow.read_text(encoding='utf-8').replace('\r\n', '\n')
        for found in JOB.finditer(text[text.index('\njobs:\n'):]):
            yield workflow.name, found[1], re.split(r'(?=^      - )', found[0], flags=re.M)


def maven_caches():
    """Yields (workflow, job, dependency paths or None) for every setup-java step that caches Maven."""
    for workflow, job, steps in jobs():
        for step in steps:
            if 'uses: actions/setup-java@' not in step or not re.search(r'^          cache: maven\s*$', step, re.M):
                continue
            single = re.search(r'^          cache-dependency-path: (?!\|)(\S.*)$', step, re.M)
            block = re.search(r'^          cache-dependency-path: \|\n((?:            \S.*\n)+)', step, re.M)
            if single:
                paths = (single[1].strip(),)
            elif block:
                paths = tuple(line.strip() for line in block[1].splitlines())
            else:
                paths = None
            yield workflow, job, paths


class MavenCacheTest(unittest.TestCase):
    def setUp(self):
        self.caches = list(maven_caches())

    def test_the_guard_reads_every_maven_cache_of_the_workflows(self):
        found = {(workflow, job) for workflow, job, _ in self.caches}
        for expected in [('quality-gates.yml', 'backend-reuse'), ('quality-gates.yml', 'backend-tests'),
                         ('quality-gates.yml', 'issuer-security'), ('dependency-audit.yml', 'maven-audit')]:
            self.assertIn(expected, found)
        raw = sum(len(re.findall(r'^          cache: maven\s*$', path.read_text(encoding='utf-8'), re.M))
                  for path in WORKFLOWS.glob('*.yml'))
        self.assertEqual(len(self.caches), raw, 'a Maven cache outside a setup-java step is not covered by this guard')

    def test_every_release_job_names_its_own_dependency_files(self):
        for workflow, job, paths in self.caches:
            if (workflow, job) in MANUAL_ONLY:
                continue
            with self.subTest(workflow=workflow, job=job):
                self.assertTrue(paths, 'without cache-dependency-path the job shares the default `**/pom.xml` key')

    def test_no_two_jobs_share_a_cache_key(self):
        seen = {}
        for workflow, job, paths in self.caches:
            key = tuple(sorted(paths)) if paths else ('**/pom.xml',)
            with self.subTest(workflow=workflow, job=job):
                self.assertNotIn(key, seen, f'the same key as {seen.get(key)}: the first job to finish decides what both restore')
            seen[key] = (workflow, job)

    def test_every_dependency_path_exists(self):
        # setup-java fails the job when a path matches no file.
        for workflow, job, paths in self.caches:
            for pattern in paths or ():
                with self.subTest(workflow=workflow, job=job, pattern=pattern):
                    self.assertFalse(pattern.startswith('/') or '..' in pattern.split('/'))
                    self.assertTrue(any(match.is_file() for match in ROOT.glob(pattern)), 'no file matches')

    def test_the_job_that_resolves_nothing_cannot_write_a_dependency_cache(self):
        paths = {job: found for workflow, job, found in self.caches if workflow == 'quality-gates.yml'}
        reuse = paths['backend-reuse']
        self.assertEqual(reuse, ('backend/.mvn/wrapper/maven-wrapper.properties',))
        self.assertFalse(any(path.endswith('pom.xml') for path in reuse))
        # It prints the Maven version and nothing else; a dependency build added here would need a real key.
        job = ''.join(next(steps for workflow, name, steps in jobs() if name == 'backend-reuse'))
        self.assertNotIn('mvnw', job)
        self.assertNotIn('maven_dependency_preflight', job)

    def test_the_shards_cache_what_they_resolve_before_the_tests(self):
        paths = next(found for workflow, name, found in self.caches if name == 'backend-tests')
        self.assertEqual(set(paths), {'backend/pom.xml', 'backend/build-support/**/pom.xml'})
        steps = next(steps for workflow, name, steps in jobs() if name == 'backend-tests')
        preflight = next(step for step in steps if 'maven_dependency_preflight.py --pom backend/pom.xml' in step)
        # Every shard resolves the whole set, also when its tests are reused: any of them may save the cache.
        self.assertIn("if: needs.changes.outputs.backend == 'true'\n", preflight)
        self.assertNotIn('reused', preflight)
        self.assertNotIn('matrix.shard ==', preflight)

    def test_a_job_builds_the_local_maven_tooling_before_it_resolves_a_pom_that_uses_it(self):
        # The poms manage plugins built from backend/build-support (com.hunt.build). With the shared cache a job
        # could find a copy another job had installed weeks earlier; with its own cache it must build them itself.
        checked = 0
        for workflow, job, steps in jobs():
            resolving = [index for index, step in enumerate(steps)
                         if 'maven_dependency_preflight.py' in step or re.search(r'mvnw .*\bverify\b', step)]
            if not resolving:
                continue
            checked += 1
            with self.subTest(workflow=workflow, job=job):
                tooling = [index for index, step in enumerate(steps) if 'build-support/pom.xml install' in step]
                self.assertTrue(tooling, 'the job resolves a pom but never builds backend/build-support')
                self.assertLess(tooling[0], resolving[0])
        self.assertGreaterEqual(checked, 3, 'backend shards, the issuer job and the audit must be covered')
        for pom in ['backend/pom.xml', 'infrastructure/keycloak/security-generation/pom.xml']:
            self.assertIn('<groupId>com.hunt.build</groupId>', (ROOT / pom).read_text(encoding='utf-8'))

    def test_the_issuer_cache_covers_the_tooling_it_builds(self):
        paths = next(found for workflow, name, found in self.caches if name == 'issuer-security')
        self.assertEqual(set(paths), {'infrastructure/keycloak/security-generation/pom.xml',
                                      'backend/build-support/**/pom.xml'})


if __name__ == '__main__':
    unittest.main()
