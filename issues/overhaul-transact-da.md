# ISSUE overhaul-transact-da: what to solve when semantic.transact and semantic.DA are overhauled

- Opened: 2026-12-16, Portfolio 0.8.5 (in development)
- Status: collecting. Nothing here is to be fixed in 0.8.5, except where an item says so.
- Tags: `ISSUE overhaul-transact-da #<n>` in the source where an item is worked around, e.g.
  - semantic-doc `doctree.jserv` `DocResHelper.dburi()`, #1

This is the one place collecting the problems whose right fix is in the lower layers, semantic.transact or
semantic.DA, and which upper layers (docsync.jserv, jserv-album, doctree.jserv) work around until then.
To add one: the next number, what's wrong, how it's worked around, the evidence. Numbers are never reused.

| # | Item | Layer | Severity | Worked around |
|---|---|---|---|---|
| 1 | No virtual file system: files are accessed by real paths everywhere | transact | design | uris composed by `ExtFilePaths` |
| 2 | Files are written / moved while the sql is built, not with the commit | transact | data integrity | no |
| 3 | A failed write or move is recorded as an empty uri | transact | data loss | no |
| 4 | Moving an ext-file puts it outside the volume | DA | data loss | **fixed** 2026-12-16, semantic.DA 1.5.35 |
| 5 | An ext-file's content can't be replaced | DA | function | delete & insert, or no semantics |
| 6 | Ext-file contents are base64 strings in memory | transact | performance | large files by block chain / 206 |
| 7 | `ShFullpath2` keeps a null fullpath given by `values()` | DA | function | the importer leaves the column out |
| 8 | Fullpaths are composed before the rows are committed | DA | function | rows inserted depth first |
| 9 | A bad semantics configuration doesn't stop the start | DA | function | doctree.jserv checks its own |
| 10 | A replaced doc gets a new synuid, references to it are lost | DA, sync engine | design | a modified doc is a new edition |
| 11 | A renamed record's file isn't found | DA | function | **fixed** 2026-12-16, semantic.DA 1.5.35 |
| 12 | Paths are resolved by environment variables, which the caller doesn't own | transact | design | settings.json's value is set over the system's |
| 13 | Opening a connection with an upgrade is done above the DA layer | DA | design | doctree.jserv `Rstree.connect()` |

## Ext-files: #1 - #6, #11, #12

### The direction (Ody, 2026-12-16)

`ShExtFilev2` should only split a row into a file's token (the uri, for the db) and its content (for the
file system). Persisting the content is the job of a virtual file system, provided by semantic.transact, an
environment like a docker's volumes. Then semantic.DA has no file access.

    VFS (semantic.transact)        mounts: $VOLUME_HOME -> /real/folder, given by the caller, see #12
        write / replace / move / delete / open (uri), streams
        staged by a transaction, done when it commits, undone when it fails
        resolve(uri) -> real path, only for other processes: html-service, sphinx-build, exiftool

    ShExtFilev2 (semantic.DA)      a row -> the uri + a VFS operation of the row's transaction
    docsync.jserv, doctree.jserv   the same VFS, no java.io.File of their own

The uris recorded in the dbs, `$VOLUME_HOME/<sub folders>/<file>`, are already of that form: nothing to
convert in h_photos (ef2.0), nor in doctree.db since doctree.jserv 0.1.8.

### #1 No virtual file system

A uri is resolved to a real path, then used by java.io / nio, in each layer by itself:
- semantic.transact: `ExtFileInsertv2`, `ExtFileUpdatev2`, `ExtFilePaths.avoidConflict()`, `Funcall` extfile()
- semantic.DA: `ShExtFilev2.onDelete()`
- docsync.jserv: `SynssionPeer.resolveRef206Stream()`, `ExpSynodetier.ref2physical()`: the file moved by
  themselves, the uri then updated with `nonsemantext()`, as #5
- semantic.jserv: `DocUtils.createSynfile()` (1.6.5), the file moved to the new record's path, as
  `ExpDoctier.endBlock()` did before
- doctree.jserv: `DocResHelper`, `HtmlBuilder`, `StoryPages`. Since 0.1.9 the html packages and the stories'
  pages are album records (`DocUtils.createSynfile()`, ef2.0); only the working files (doctree.temp,
  doctree.build, the package before it's recorded) and the packages before 0.8.5 (htmlUri) are still paths

Resolving a uri is the work of semantic.transact: `ExtFilePaths.decodeUriPath(dburi)`, to be `vfs.resolve(uri)`.
Both `ShExtFilev2.resolvUri()` of semantic.DA are deprecated since 1.5.35, and only call it. Still to be changed:

| Calls | Where |
|---|---|
| `resolvUri(conn, docId, dburi, pname, meta)` | jserv-album `SynDocollects`, `DocreateHandler`; semantic.jserv `DocUtils.resolvExtroot()`, which nobody calls |
| `resolvUri(dburi)` | semantic.jserv `DocUtils.resolvExtpath_byeid()`, `resolvExtpath_byuid()`; doctree.jserv `StoryPages` |

Staying in semantic.DA: `ShExtFilev2.getFileRoot()` and `getExtPaths()`, the configured semantics of how a row's
uri is composed.

Found by: a moved volume broke publishing, as doctree.jserv recorded absolute paths (fixed in 0.1.8).

### #2 Files are written while the sql is built

`ExtFileInsertv2.sql()` writes the file, `ExtFileUpdatev2.sql()` moves it, when the statement is turned into
sql, before it's executed. If the transaction fails, or is never committed, the file stays (insert), or is
moved with the row still telling the old uri (update). Only the deleting is after the commit
(`addOnRowsCommitted`). The FIXME in `ExtFileUpdatev2.sql()` says the same of moving.

Verified 2026-12-16, semantic.DA 1.5.34: an insert only built, `Insert.commit(ctx, sqls)`, not executed:
0 rows, the file exists.

### #3 A failed write is recorded as an empty uri

Both `sql()` catch the IOException, print it, and return `''`: the row is committed with an empty uri, the
caller isn't told. E.g. the disk is full.

### #4 Moving an ext-file puts it outside the volume (fixed)

Fixed 2026-12-16, semantic.DA 1.5.35: the root is the configured one, and the file keeps its name, also if the
record is renamed in the same update. Tests: `ShExtFilev2Test` ($VOLUME), `DASemantextTest.testExtfilev2()`. What it was:

`ShExtFilev2.onUpdate()`, when a sub folder's field of a row is updated (e.g. h_photos.folder):

    new ExtFileUpdatev2(oldUriPk[1], oldUriPk[1], oldName)     // (volume, recId, filename), [1] is the pk

The pk is given as the volume, and the old name, already prefixed with the pk, is prefixed again.

Verified 2026-12-16, semantic.DA 1.5.34, test's semantics (root `uploads`), folder 2022-10 -> 2022-11:

    uri before:  uploads/zsu.ua/ody/2022-10/00002H probe.jpg
    uri after:   00002H/zsu.ua/ody/2022-11/00002H 00002H probe.jpg
    expected:    uploads/zsu.ua/ody/2022-11/00002H probe.jpg

The uri has no `$VOLUME_HOME` any more, so a synode moves the file into a folder of its own WEB-INF: not
backed up, nor moved, with the volume. `DASemantextTest.testExtfilev2()` didn't find it: it only checked
the file existed where the new uri said.

No code of jserv-album, docsync.jserv or doctree.jserv updates these fields of h_photos by semantics
(searched at 878c0a1). A client's generic update request (`AnUpdate`, registered by the synode) could.

### #5 An ext-file's content can't be replaced

`ShExtFilev2.onUpdate()` throws if the uri is updated: "Use delete & insert instead". So:
- replacing a committed doc is a delete & insert, see #10;
- docsync.jserv updates uris with `nonsemantext()`;
- doctree.jserv can't have ef2.0 on s_docs.htmlUri and s_stories.htmlUri, which are updated at each build or
  commit; it uses `ExtFilePaths`' rules only. So deleting a record doesn't delete its file.

### #6 Contents are base64 strings in memory

`ExtFileInsertv2.b64()` takes the whole content, decodes it in memory ("a stream mode is needed", its ISSUE
and FIXME comments).

### #11 A renamed record's file isn't found (fixed)

Only h_photos.docname updated, tea.jpg -> coffee.jpg, run on 1.5.34's `resolvUri()`:

    docname             coffee.jpg
    uri, file on disk   $VOLUME_Y/zsu.ua/ody/2022-10/00002J tea.jpg
    resolvUri(uri)                                   00002J tea.jpg       exists
    resolvUri(conn, pid, uri, docname, meta)         00002J coffee.jpg    doesn't exist

Fixed 2026-12-16, semantic.DA 1.5.35: the second takes the uri only, as the first. The rule: **the uri tells
where the file is; docname is only the name shown, and never changes the uri**, alone or with the folders:

| Updated | uri | File |
|---|---|---|
| docname | untouched | untouched |
| docname, and the same folders | untouched | untouched |
| folders, with or without docname | the folders changed, the name kept | moved |

Changing the uri is also logged as a change of the record for the other synodes (`DBSynmantics.logChange()`),
where the pids, so the uris, are different. Tests: `ShExtFilev2Test`.

Still so: to move a file, all the sub folders' fields must be given, otherwise the update is refused.

### #12 Paths are resolved by environment variables

Raised by Ody, 2026-12-16: semantic.transact shouldn't resolve paths according to env-vars, as they are
affected not only by the caller. It breaks encapsulation.

The upper layer knows the volume, but passes it through a global of the process:

    settings.json   vol_name: VOLUME_HOME, volume: /vol/A
    AppSettings.updateEnvs()     System.setProperty("VOLUME_HOME", "/vol/A")        (docsync.jserv)
    EnvPath.replaceEnv()         System.getProperty(), then a copy of System.getenv() and the properties
                                 taken when the class is loaded, plus extendEnv()   (semantic.transact)

Run 2026-12-16, semantic.transact 1.5.83, always the same call, with a WEB-INF of /app/WEB-INF and
uri = `$VOLUME_HOME/ody/2022-10/00002J tea.jpg`:

| What happened before the call | Resolved to |
|---|---|
| only the OS has VOLUME_HOME=/os/vol | /os/vol/ody/2022-10/00002J tea.jpg |
| synode A sets its property, /vol/A | /vol/A/ody/2022-10/00002J tea.jpg |
| any other code in the JVM sets it, /vol/B | /vol/B/ody/2022-10/00002J tea.jpg |
| then extendEnv(VOLUME_HOME, /vol/C) | /vol/B/..., extendEnv() has no effect |
| a variable nobody set | /ody/2022-10/00002J tea.jpg, the root of the disk, with only a warning |

So the result depends on who was the last, not on the arguments; two synodes in a JVM must use different
names (VOLUME_HUB, VOLUME_PRV, ... in the tests); a wrong or missing setting isn't an error.

A synode in the field is safe as long as it's the only one setting the name, since its property is prior to
the OS' variable. `Rstree.connect()` (doctree.jserv) compares `$VOLUME_HOME` with the volume it's given, and
warns.

The direction: the name is kept in the uris, as the name of a mount, not of an environment variable. The
caller gives the mounts, and semantic.transact only looks up there:

    vfs = new VFS().mount("VOLUME_HOME", settings.volume)      // the upper layer, for each instance
    st  = new DATranscxt(conn, vfs)
    vfs.resolve(uri)                                           // not mounted: throws

- No record is converted: `$VOLUME_HOME/...` in the dbs stays as it is.
- If the OS' variables are wanted, e.g. `$HOME` in settings.json, the application expands them once, when
  loading the settings, and passes the result down.
- `Transcxt.cfgroot`, what a relative volume is relative to, is a static of the same kind: to be the VFS' too.
- To be changed with it, the users of `EnvPath.replaceEnv()` / `decodeUri()`: `ExtFilePaths`, `IUser`
  (semantic.transact); `AbsConnect`, `Connects`, `Syntities`, `DocRef` (semantic.DA); `BlockChain`, `AppSettings`
  (semantic-jserv); `DocResHelper`, `Rstree` (doctree.jserv); `HtmlServer` (html-service).

## Semantics: #7 - #9, #13

### #7 `ShFullpath2` keeps a null fullpath given by `values()`

A null given through `Insert.values()` reaches the handler as an ExprPart, not a Java null, so it's taken as
given, and the path isn't composed. Worked around: doctree.jserv's `Outliner` leaves the column out.

### #8 Fullpaths are composed before the rows are committed

Multi-row inserts need the parents' paths, still pending in the same statement. Planned: an event after the
transaction, reshaping the sub tree. Until then rows are provided depth first.

### #9 A bad semantics configuration doesn't stop the start

`initConfigs()` goes on with a broken or missing semantics; a table without its handlers is written with no
keys or paths. Worked around: `Rstree.checkSemantics()` (doctree.jserv) checks those it needs.

### #13 Opening a connection with an upgrade is done above the DA layer

Raised by Ody, 2026-12-24: semantic.DA is the data access layer, it manages data access. doctree.jserv's
`Rstree.connect()` actually extends it: opening the connection gives it a chance to upgrade the db. It's a
patched function, to be moved into semantic.DA.

What `Rstree.connect(webinf, volume, synode, picks, volroot)` does today, all for one sqlite file:

    the db path            by name convention, <volume>/doctree.db (no connects.xml entry)
    the picking list       DbPicks.load(picks): picks, inits (io.oz.syn.dbpicks, doctree.jserv)
    upgrade                DoctreeDBUpgrade.upgrade(): copy the tables if the columns differ, or if a pick's
                           values are to be converted (DbPick.conv, e.g. volume-uri: absolute paths ->
                           $VOLUME_HOME/..., DB-PICKING-0.8.5); backup, then the new file swapped in
    register               Connects.addSqlite(conn, dbpath, smtcs)            (semantic.DA, already)
    report                 an upgrade error is kept, the synode starts, setup() answers why

Only the last but one is in semantic.DA. The rest is generic: any table described by a `SemanticTableMeta` with
a picking list can be upgraded the same way, e.g. the synode's own dbs (doc-jserv.db, jserv-main.db) by
docsync.jserv, which has no such step.

The direction:

    Connects.addSqlite(conn, dbpath, smtcs, upgrade)      // semantic.DA
        upgrade = new DbUpgrade(picks, metas...)           // the picking list's types, the copying, the backup
        opened -> upgrade.run(conn) -> registered; a failure is kept for the connection, not thrown

- `io.oz.syn.dbpicks` (`DbPicks`, `DbPick`, `DbInitRow`, `DbLogic`) and `DoctreeDBUpgrade` move from
  doctree.jserv to semantic.DA; doctree.jserv only gives its metas and its picking list's path.
- `DbPick.conv` (#12): the volume-uri conversion needs the volume's variable, to be the VFS' mount, not an env var.
- Only the metas' tables are copied: any other table in the file is dropped, with a warning. Fine for
  doctree.db, but a generic upgrade must copy, or refuse, tables it doesn't know.
- Python's twin, semantics.py3 `dbpicks.py`, stays as it is: it only checks the marks.
- Tests: `DoctreeDBUpgradeTest`, `MoveVolumeTest`, `DbPicksTest` (doctree.jserv) move with it.

## Sync engine: #10

### #10 A replaced doc gets a new synuid

As #5, a modified doc is deleted and inserted, so `io_oz_synuid` changes, and the references to it are lost;
the pk differs across synodes, so it can't be the reference either. Decided 2026-11-03: no change of the
engine for now; a modified doc is a new edition, references are to be re-linked by users.

## Related

- `EnvPath.encodeUri(volume, path)` (semantic.transact 1.5.83): a real path in the volume into a uri, the reverse
  of `decodeUri()`. It reads the variable's value as `decodeUri()` does, so it's of #12 too: to be `vfs.uri(path)`.
- [upgrade-config-picks.md](upgrade-config-picks.md): how old values are picked at an upgrade.
