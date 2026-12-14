# SPDX-License-Identifier: Apache-2.0
# Copyright The Robinauts Authors

"""The Android client's licence gate (scripts/android_licence_gate.py).

The gate is the only thing standing between a forbidden dependency and the
APK, so what it decides is tested here rather than trusted. The last tests
read the repository itself, so that the document, the lockfile and the gate
cannot drift apart unnoticed.
"""

import io
from pathlib import Path

import pytest
from android_licence_gate import (
    EXCEPTIONS_SECTION,
    Finding,
    Module,
    Verdict,
    assess,
    licences_with_parents,
    parse_pom,
    pom_url,
    read_exceptions,
    read_lockfile,
    read_repositories,
    report,
    resolve,
    runtime_configurations,
    unplaced_configurations,
)
from licence_gate import parse_policy

ROOT = Path(__file__).resolve().parents[3]

POLICY_DOCUMENT = """# A policy

### Allowed

Apache-2.0, MIT, BSD-3-Clause.

### Restricted

MPL-2.0, CDDL-1.x.

## Restricted dependencies in use

| package | licence | scope | why it is acceptable |
|---|---|---|---|
| `nothing` | MPL-2.0 | runtime | a row |

## Excepted development-only dependencies

| package | version | licence | why it is acceptable |
|---|---|---|---|

## Excepted licence texts

| package | version | licence | why it is acceptable |
|---|---|---|---|

## Gradle dependencies with unreadable metadata

| module | version | licence | why it is acceptable |
|---|---|---|---|
| `com.example:quiet` | 1.2.3 | Apache-2.0 | read in the upstream LICENSE |
"""

POM = """<?xml version="1.0" encoding="UTF-8"?>
<project xmlns="http://maven.apache.org/POM/4.0.0">
  <groupId>com.example</groupId>
  <artifactId>thing</artifactId>
  <version>1.0</version>
  <licenses>
    <license>
      <name>The Apache Software License, Version 2.0</name>
      <url>http://www.apache.org/licenses/LICENSE-2.0.txt</url>
    </license>
  </licenses>
</project>
"""

POM_WITHOUT_LICENCE = """<?xml version="1.0" encoding="UTF-8"?>
<project xmlns="http://maven.apache.org/POM/4.0.0">
  <groupId>com.example</groupId>
  <artifactId>thing</artifactId>
  <version>1.0</version>
  <parent>
    <groupId>com.example</groupId>
    <artifactId>parent</artifactId>
    <version>2.0</version>
  </parent>
</project>
"""

POM_WITHOUT_PARENT = """<?xml version="1.0" encoding="UTF-8"?>
<project xmlns="http://maven.apache.org/POM/4.0.0">
  <groupId>com.example</groupId>
  <artifactId>thing</artifactId>
  <version>1.0</version>
</project>
"""


def policy():
    return parse_policy(POLICY_DOCUMENT)


def exceptions():
    return read_exceptions(POLICY_DOCUMENT)


# ---------------------------------------------------------------------------
# The lockfile
# ---------------------------------------------------------------------------


def test_the_lockfile_names_the_module_and_its_configurations():
    modules = read_lockfile(
        "# a comment\n"
        "androidx.core:core-ktx:1.15.0=debugRuntimeClasspath,releaseRuntimeClasspath\n"
        "empty=lintChecks\n"
    )
    assert len(modules) == 1
    assert modules[0].coordinate == "androidx.core:core-ktx:1.15.0"
    assert modules[0].name == "androidx.core:core-ktx"
    assert modules[0].configurations == (
        "debugRuntimeClasspath",
        "releaseRuntimeClasspath",
    )


def test_a_configuration_with_nothing_in_it_names_no_module():
    modules = read_lockfile("empty=androidApis,lintChecks\n")
    assert modules == []


def test_the_runtime_configurations_are_the_ones_that_go_into_the_apk():
    configurations = (
        "debugCompileClasspath",
        "debugRuntimeClasspath",
        "kotlinCompilerClasspath",
        "releaseRuntimeClasspath",
    )
    assert runtime_configurations(configurations) == (
        "debugRuntimeClasspath",
        "releaseRuntimeClasspath",
    )


def test_the_classpath_of_a_test_is_not_the_classpath_of_the_apk():
    """A test runs on a machine, so nothing of it goes into the APK."""
    configurations = (
        "debugRuntimeClasspath",
        "debugUnitTestRuntimeClasspath",
        "debugAndroidTestRuntimeClasspath",
        "releaseRuntimeClasspath",
    )
    assert runtime_configurations(configurations) == (
        "debugRuntimeClasspath",
        "releaseRuntimeClasspath",
    )


def test_a_module_that_only_a_test_uses_is_not_shipped():
    modules = {
        module.name: module
        for module in read_lockfile(
            "junit:junit:4.13.2=debugUnitTestRuntimeClasspath\n"
            "com.google.zxing:core:3.5.3=debugRuntimeClasspath,debugAndroidTestRuntimeClasspath\n"
        )
    }
    assert runtime_configurations(modules["junit:junit"].configurations) == ()
    assert runtime_configurations(modules["com.google.zxing:core"].configurations) == (
        "debugRuntimeClasspath",
    )


def test_a_configuration_named_for_the_runtime_that_the_gate_does_not_know_is_refused():
    assert unplaced_configurations(("debugRuntimeElements",)) == ("debugRuntimeElements",)
    assert unplaced_configurations(("debugRuntimeClasspath",)) == ()
    assert unplaced_configurations(("kotlinCompilerClasspath",)) == ()


# ---------------------------------------------------------------------------
# The repositories
# ---------------------------------------------------------------------------


def test_the_repositories_are_read_out_of_the_settings_file():
    settings = """
    dependencyResolutionManagement {
        repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
        repositories {
            google()
            mavenCentral()
        }
    }
    """
    assert read_repositories(settings) == [
        "https://dl.google.com/dl/android/maven2",
        "https://repo1.maven.org/maven2",
    ]


def test_a_repository_the_gate_does_not_know_is_a_failure():
    settings = """
    dependencyResolutionManagement {
        repositories {
            google()
            maven { url = uri("https://example.com/maven") }
        }
    }
    """
    with pytest.raises(Exception, match="does not know"):
        read_repositories(settings)


def test_a_settings_file_without_the_block_is_a_failure():
    with pytest.raises(Exception, match="dependencyResolutionManagement"):
        read_repositories("plugins { }\n")


# ---------------------------------------------------------------------------
# The POMs
# ---------------------------------------------------------------------------


def test_a_pom_states_its_licence_and_its_parent():
    pom = parse_pom(POM.encode())
    assert pom.names == ("The Apache Software License, Version 2.0",)
    assert pom.parent is None


def test_a_pom_that_states_no_licence_names_its_parent():
    pom = parse_pom(POM_WITHOUT_LICENCE.encode())
    assert pom.names == ()
    assert pom.parent == ("com.example", "parent", "2.0")


def test_a_pom_states_several_licences_when_it_states_several():
    pom = parse_pom(b"""<project>
        <licenses>
          <license><name>MIT</name></license>
          <license><name>Apache-2.0</name></license>
        </licenses>
        </project>""")
    assert pom.names == ("MIT", "Apache-2.0")


def test_a_licence_is_inherited_from_the_parent_as_maven_reads_it():
    poms = {
        ("com.example", "thing", "1.0"): POM_WITHOUT_LICENCE.encode(),
        ("com.example", "parent", "2.0"): POM.encode(),
    }
    names = licences_with_parents(
        lambda coordinate: poms[coordinate], ("com.example", "thing", "1.0")
    )
    assert names == ["The Apache Software License, Version 2.0"]


def test_a_chain_of_parents_that_loops_ends_where_it_loops():
    poms = {
        ("com.example", "one", "1.0"): b"""<project><parent>
            <groupId>com.example</groupId><artifactId>two</artifactId><version>1.0</version>
            </parent></project>""",
        ("com.example", "two", "1.0"): b"""<project><parent>
            <groupId>com.example</groupId><artifactId>one</artifactId><version>1.0</version>
            </parent></project>""",
    }
    names = licences_with_parents(
        lambda coordinate: poms[coordinate], ("com.example", "one", "1.0")
    )
    assert names == []


# ---------------------------------------------------------------------------
# The names POMs write
# ---------------------------------------------------------------------------


@pytest.mark.parametrize(
    ("name", "identifier"),
    [
        ("The Apache Software License, Version 2.0", "Apache-2.0"),
        ("The Apache License, Version 2.0", "Apache-2.0"),
        ("Apache License, Version 2.0", "Apache-2.0"),
        ("Apache 2.0", "Apache-2.0"),
        ("Apache-2.0", "Apache-2.0"),
        ("The MIT License", "MIT"),
        ("BSD-3-Clause", "BSD-3-Clause"),
        ("GNU LESSER GENERAL PUBLIC LICENSE 2.1", "LGPL-2.1"),
    ],
)
def test_the_spellings_a_pom_writes(name, identifier):
    assert resolve(name) == identifier


@pytest.mark.parametrize(
    "name",
    [
        "Bouncy Castle Licence",
        "Similar to Apache License but with the acknowledgment clause removed",
        "BSD style",
    ],
)
def test_a_name_the_gate_cannot_read_resolves_to_nothing(name):
    assert resolve(name) is None


# ---------------------------------------------------------------------------
# The verdicts
# ---------------------------------------------------------------------------


def module(name="com.example:thing", version="1.0"):
    return Module("com.example", name.split(":")[1], version, ("debugRuntimeClasspath",))


def test_a_module_on_the_allowed_list_passes():
    finding = assess(
        module(),
        ["The Apache Software License, Version 2.0"],
        policy(),
        exceptions(),
    )
    assert finding.ok
    assert finding.verdict is Verdict.ALLOWED


def test_a_forbidden_licence_fails_and_no_row_covers_it():
    finding = assess(
        module(),
        ["GNU LESSER GENERAL PUBLIC LICENSE 2.1"],
        policy(),
        exceptions(),
    )
    assert not finding.ok
    assert finding.verdict is Verdict.FORBIDDEN


def test_a_module_that_states_no_licence_fails_without_a_row():
    finding = assess(module(), [], policy(), {})
    assert not finding.ok
    assert "no licence at all" in finding.detail


def test_a_row_says_which_licence_a_module_that_states_none_has():
    finding = assess(
        Module("com.example", "quiet", "1.2.3", ("debugRuntimeClasspath",)),
        [],
        policy(),
        exceptions(),
    )
    assert finding.ok


def test_a_row_written_for_another_version_does_not_cover_the_module():
    finding = assess(
        Module("com.example", "quiet", "1.2.4", ("debugRuntimeClasspath",)),
        [],
        policy(),
        exceptions(),
    )
    assert not finding.ok
    assert "1.2.3" in finding.detail


def test_a_row_that_says_a_licence_off_the_allowed_list_does_not_cover_the_module():
    exceptions_with_a_bad_licence = {
        "com.example:quiet": type(exceptions()["com.example:quiet"])(
            module="com.example:quiet",
            version="1.2.3",
            licence="MPL-2.0",
            reason="a row",
        )
    }
    finding = assess(
        Module("com.example", "quiet", "1.2.3", ("debugRuntimeClasspath",)),
        [],
        policy(),
        exceptions_with_a_bad_licence,
    )
    assert not finding.ok


def test_a_row_for_a_module_that_now_states_a_licence_is_no_longer_needed():
    finding = assess(
        Module("com.example", "quiet", "1.2.3", ("debugRuntimeClasspath",)),
        ["Apache-2.0"],
        policy(),
        exceptions(),
    )
    assert not finding.ok
    assert "no longer needed" in finding.detail


def test_the_worst_of_several_claims_decides():
    finding = assess(
        module(),
        ["Apache-2.0", "GNU General Public License 2.0"],
        policy(),
        {},
    )
    assert finding.verdict is Verdict.FORBIDDEN


# ---------------------------------------------------------------------------
# The table of exceptions
# ---------------------------------------------------------------------------


def test_the_table_is_read_by_its_column_headings():
    table = exceptions()
    assert set(table) == {"com.example:quiet"}
    assert table["com.example:quiet"].version == "1.2.3"
    assert table["com.example:quiet"].licence == "Apache-2.0"


def test_a_document_without_the_table_is_a_failure():
    with pytest.raises(Exception, match="unreadable metadata"):
        read_exceptions("# A policy\n")


def test_a_row_naming_no_module_is_a_failure():
    document = POLICY_DOCUMENT.replace("`com.example:quiet`", "com.example:quiet")
    with pytest.raises(Exception, match="backticks"):
        read_exceptions(document)


# ---------------------------------------------------------------------------
# The report
# ---------------------------------------------------------------------------


def test_the_report_says_what_failed():
    finding = Finding(
        Module("com.example", "thing", "1.0", ()),
        Verdict.FORBIDDEN,
        ("GPL-3.0",),
        ("GPL-3.0",),
        "a forbidden licence",
    )
    out = io.StringIO()
    assert report(type("Outcome", (), {"findings": [finding], "build_time": 3})(), out) == 1
    assert "FAIL com.example:thing:1.0" in out.getvalue()
    assert "GPL-3.0" in out.getvalue()


def test_the_report_passes_a_clean_run():
    finding = Finding(
        Module("com.example", "thing", "1.0", ()),
        Verdict.ALLOWED,
        ("Apache-2.0",),
        ("Apache-2.0",),
    )
    out = io.StringIO()
    assert report(type("Outcome", (), {"findings": [finding], "build_time": 3})(), out) == 0
    assert "passes the policy" in out.getvalue()


# ---------------------------------------------------------------------------
# The repository itself
# ---------------------------------------------------------------------------


def test_the_policy_document_has_the_table_the_gate_reads():
    document = (ROOT / "DEPENDENCIES.md").read_text(encoding="utf-8")
    assert EXCEPTIONS_SECTION in document
    assert read_exceptions(document) is not None


def test_every_row_of_the_table_names_a_module_the_client_ships():
    document = (ROOT / "DEPENDENCIES.md").read_text(encoding="utf-8")
    lockfile = (ROOT / "clients/android/app/gradle.lockfile").read_text(encoding="utf-8")
    shipped = {
        module.name.lower()
        for module in read_lockfile(lockfile)
        if runtime_configurations(module.configurations)
    }
    for key in read_exceptions(document):
        assert key in shipped


def test_the_client_ships_a_runtime_classpath_the_gate_can_read():
    lockfile = (ROOT / "clients/android/app/gradle.lockfile").read_text(encoding="utf-8")
    shipped = [
        module
        for module in read_lockfile(lockfile)
        if runtime_configurations(module.configurations)
    ]
    assert len(shipped) > 0
    assert all(module.configurations for module in shipped)


def test_the_gate_reads_the_repositories_the_client_resolves_from():
    settings = (ROOT / "clients/android/settings.gradle.kts").read_text(encoding="utf-8")
    assert read_repositories(settings) == [
        "https://dl.google.com/dl/android/maven2",
        "https://repo1.maven.org/maven2",
    ]


def test_the_pom_of_a_module_is_where_maven_publishes_it():
    assert pom_url(
        "https://repo1.maven.org/maven2",
        ("com.google.guava", "listenablefuture", "1.0"),
    ) == (
        "https://repo1.maven.org/maven2/com/google/guava/listenablefuture/1.0/"
        "listenablefuture-1.0.pom"
    )
