# Workflows

| Workflow | Started | What it does |
|---|---|---|
| `synodes-linux-closed-test.yml` | by hand | Central + 3 Linux synodes as systemd services, a push from the C++ test client, `h_photos` checked |
| `synodes-linux-upgrade-test.yml` | by hand | The Linux closed test, then `synode-upgrade-srv` on every synode, then the checks again |
| `synodes-windows-closed-test.yml` | by hand | The same on Windows: synodes as Windows services, a push from the Java (Android) client |
| `synodes-windows-upgrade-test.yml` | by hand | The Windows closed test, then `upgrade.exe` on every synode, then the checks again |
| `version-revival-7days.yml` | every 6 days, or by hand | Builds the test clients, echoes to the central, keeps the vcpkg cache alive |
| `picking-marks.yml` | on a push changing a picking list, or by hand | The upgrade picking lists (`doctree-picks.json`, `resource.json` config_picks) against their marks in antson, semantic-doc and html-service |
| `exif-parse-test.yml` | weekly, on a push changing the exif parser or test media, or by hand | Every exiftool a synode may run (the distros' apt packages, the newest release, older CPAN releases; Linux and Windows) against the test media: file type, mime, size, geo x / y, width / height, rotation, from `exiftool -s -n` first, then guessed; the current `Exiftool.parseExif()` is reported |

Start one from the Actions tab: pick the workflow, **Run workflow**, choose the branch (e.g.
`portfolio-0.8`). The test resources and their details are in [`../closed-test/README.md`](../closed-test/README.md).

## Starting a workflow from the command line

All six workflows have a `workflow_dispatch` trigger, so the GitHub CLI can start them like the
**Run workflow** button. `--ref` is the branch whose workflow file and sources are used; each `-f`
sets one input of the run form, and an input left out takes its default.

```bash
R=odys-z/semantic-jserv      # for this terminal session; set it again in a new one

# Linux / Windows closed test: the package built from the latest sources, the default central and Anclient branch
gh workflow run synodes-linux-closed-test.yml   -R $R --ref portfolio-0.8
gh workflow run synodes-windows-closed-test.yml -R $R --ref portfolio-0.8

# the same, with every input given (template: change or drop what you don't need)
gh workflow run synodes-windows-closed-test.yml -R $R --ref portfolio-0.8 \
    -f release_tag=portfolio-0.8 \
    -f central_repo=Acadynamo/Resources-release \
    -f central_release=alpha-central-0.1.8 \
    -f anclient_ref=master

# Linux / Windows upgrade test: install release_tag, then upgrade to upgrade_tag (empty: the newest package)
gh workflow run synodes-linux-upgrade-test.yml   -R $R --ref portfolio-0.8 \
    -f release_tag=portfolio-0.8 -f upgrade_tag=
gh workflow run synodes-windows-upgrade-test.yml -R $R --ref portfolio-0.8 \
    -f release_tag=portfolio-0.8 -f upgrade_tag=

# revival test, by hand (it also runs every 6 days, from the default branch)
gh workflow run version-revival-7days.yml -R $R --ref portfolio-0.8

# picking lists against their marks (it also runs on a push changing a list)
gh workflow run picking-marks.yml -R $R --ref master \
    -f antson_ref=master -f semantic_doc_ref=main -f html_service_ref=main

# follow the run just started (give GitHub a few seconds to create it), exit status = the run's result
sleep 5
id=$(gh run list -R $R --workflow synodes-windows-closed-test.yml --limit 1 --json databaseId -q '.[0].databaseId')
gh run watch $id -R $R --exit-status
gh run view $id -R $R --log-failed        # the failed steps' logs
gh run download $id -R $R -D ../run-$id   # the artifact (logs, settings, central tables)
```

Inputs and their defaults (the run form shows the same):

| Workflow | Inputs (default) |
|---|---|
| `synodes-linux-closed-test.yml` | `release_tag` (empty: built from the latest sources), `central_repo` (`Acadynamo/Resources-release`), `central_release` (`alpha-central-0.1.8`), `anclient_ref` (`master`) |
| `synodes-windows-closed-test.yml` | the same as Linux |
| `synodes-linux-upgrade-test.yml` | the same, but `release_tag` (newest), and `upgrade_tag` (newest) |
| `synodes-windows-upgrade-test.yml` | the same as Linux |
| `version-revival-7days.yml` | `anclient_ref` (`master`), `central_release` (`alpha-central-0.1.8`) |
| `picking-marks.yml` | `antson_ref` (`master`), `semantic_doc_ref` (`main`), `html_service_ref` (`main`) |
| `exif-parse-test.yml` | `cpan_versions` (`11.85 12.16 12.42 12.70`) |

## Managing the run history

Deleting a run also deletes its logs and artifacts; caches and the workflows themselves are kept.
In the browser: Actions > the workflow > a run's **⋯** > **Delete workflow run**.

With the GitHub CLI (`gh`), in Bash (Git Bash on Windows). `--workflow` takes the file name, not
its path:

```bash
R=odys-z/semantic-jserv      # for this terminal session; set it again in a new one

# list the runs of a workflow (add --status failure, success, cancelled, ... to filter)
gh run list -R $R --workflow synodes-windows-closed-test.yml --limit 100

# delete the failed runs of a workflow
gh run list -R $R --workflow synodes-windows-closed-test.yml --status failure --limit 500 \
    --json databaseId -q '.[].databaseId' |
  xargs -I{} gh api -X DELETE repos/$R/actions/runs/{}

# delete all runs of a workflow
gh run list -R $R --workflow synodes-windows-closed-test.yml --limit 500 \
    --json databaseId -q '.[].databaseId' |
  xargs -I{} gh api -X DELETE repos/$R/actions/runs/{}

# delete one run (the id is the number in the run's URL)
gh api -X DELETE repos/$R/actions/runs/<run-id>

# a run in progress can't be deleted: cancel it first
gh run cancel <run-id> -R $R
```

- More runs than `--limit`: raise it, or repeat the command until `gh run list` shows nothing.
- Runs of a workflow file that was renamed or removed (e.g. the old `synode-e2e-linux.yml`) are
  deleted the same way, with the old file name; its entry leaves the Actions sidebar when no run
  is left.
- Download a run's artifact (e.g. the logs) instead of unzipping it into the repository:
  `gh run download <run-id> -R $R -D ../run-<run-id>`
