"""
The upgrade, update_srv() (synode-upgrade-srv / upgrade.exe), for both Windows services (winsrv.py)
and Linux systemd units (linunits.py).
"""
import filecmp
import json
import os
import re
import signal
import subprocess
import sys
import time
import zipfile
from datetime import datetime
from pathlib import Path
from typing import cast, Optional

from anson.io.odysz.common import Utils, LangExt
from invoke import task
from semanticshare.io.oz.jserv.docs.syn.singleton import sys_db, syn_db, doctree_db

from .__version__ import jar_ver, synodepy3_ver
from semanticshare.io.oz.syn.pkgresource import PkgResources, ver_cmp

from .installer_api import load_resources, running_resources, read_package_res, \
    resource_json, InstallerCli, dictionary_json, settings_json, web_inf, album_web_dist, web_host_json, \
    html_service_json, desktop_exe, desktop_running, desktop_dir, create_desktop_shortcut
from .sdoc import sphinx_of_installer, build_pages
from .linunits import Sudo, stop_sysunits, restart_sysunits, apply_unit_resources
from .winsrv import stop_winsrvs, restart_wsrvs, apply_winsrv_resources


@task
def run_jserv(c, bin = 'bin'):
    def signal_handler(sig, frame):
        print('Ctrl+C detected. Performing cleanup...')
        time.sleep(2) # TODO accept signal from service
        print('Cleanup finished. Exiting.')
        sys.exit(0)

    signal.signal(signal.SIGINT, signal_handler)

    cd = bin or 'bin'
    if os.name == 'nt':
        cd = re.sub('/', '\\\\', cd)

    try:
        ret = c.run(f'cd {cd} && java -jar bin/jserv-album-{jar_ver}.jar')
        print(ret.ok)
    except KeyboardInterrupt as e:
        print('KeyboardInterrupt', e)
        time.sleep(.5)



def installed_settings_error(cli: InstallerCli, sandbox: bool = False) -> Optional[str]:
    """
    :param sandbox: checking for a sandbox refresh (update_srv(sandbox=True)): settings.json must be
        a sandbox's; else it must not be one
    :return: why WEB-INF/settings.json is not an installed synode's (see update_srv() step 0), or None
    """
    st = cli.settings
    errs = []
    if not st.volume or not os.path.isabs(st.volume):
        errs.append(f'volume is not an absolute path: {st.volume}')
    if not LangExt.isblank(st.installkey) or LangExt.isblank(st.rootkey):
        errs.append('installkey is set or rootkey is empty, the synode has never been set up with it')
    if sandbox and LangExt.isblank(st.sandbox):
        errs.append('sandbox is not set: a real synode, which is upgraded as a service (without --sandbox)')
    if not sandbox and not LangExt.isblank(st.sandbox):
        errs.append(f'sandbox is "{st.sandbox}", a debugging copy, which must never be upgraded as a service '
                    f'(refresh it with --sandbox)')
    what = 'a sandbox\'s' if sandbox else 'an installed synode\'s'
    return f'{web_inf}/{settings_json} is not {what}: {"; ".join(errs)}.' if errs else None


def synode_id(cli: InstallerCli) -> str:
    ''' :return: the installation's synode id, '' if the registry isn't loaded '''
    try:
        return cli.registry.config.synid or ''
    except Exception:
        return ''


importable_ver: str = '0.8.5'
'''
The last Portfolio version the upgrader moves between (git tag portfolio-0.8.5). Since synode.py3 0.8.7, an
installation of it is not upgraded but imported into a new installation of 0.8.6 or later, and an older one
must be upgraded to it first, with the archived 0.8.5 upgrader.
'''

import_into_ver: str = '0.8.6'
'''
The only Portfolio version whose installer imports a 0.8.5 synode; later versions are upgraded from it, so they
carry no 0.8.5 code.
'''


def closed_version_error(installed: Optional[PkgResources]) -> Optional[str]:
    """
    Whether this upgrader (synode.py3 0.8.7 and later) refuses the installation, by its version.
    :param installed: the installation's bin/resource.json, None if it has none (an early 0.8.x package);
                      not running_resources(), which is this tool's own version
    :return: None if it can be upgraded (0.8.6 and later), else the warning, with what to do instead
    """
    ver = None if installed is None else installed.jar_ver()
    if ver and ver_cmp(ver, importable_ver) > 0:
        return None

    if ver and ver_cmp(ver, importable_ver) == 0:
        return (f'Portfolio {ver} cannot be upgraded to a later version.\n'
                f'  Install Portfolio {import_into_ver}, then import this synode (its volume and settings) into it,\n'
                f'  with its importer; stop this synode\'s services before importing.\n'
                f'  Then upgrade the {import_into_ver} installation to the latest version with this tool.')

    get = ('Windows: the upgrade.exe released with Portfolio 0.8.5 (synode.py3 0.8.6), run in the installation folder:\n'
           '      upgrade.exe <the 0.8.5 package>.zip') \
        if os.name == 'nt' else \
          ('Linux: synode.py3 0.8.6, the 0.8.5 upgrader:\n'
           '      pip install synode.py3==0.8.6\n'
           '      synode-upgrade-srv <the 0.8.5 package>.tar.gz')
    which = ver or f'(no {resource_json.replace(os.sep, "/")}: an early 0.8.x)'
    return (f'Portfolio {which} '
            f'cannot be upgraded or imported by this tool (synode.py3 {synodepy3_ver}).\n'
            f'  Upgrade it to Portfolio {importable_ver} first, with the archived 0.8.5 upgrader:\n'
            f'    {get}\n'
            f'  Then install Portfolio {import_into_ver}, import this synode into it, and upgrade that to the latest version.')


def update_srv(pkg_path: str, sandbox: bool = False):
    """
    Update a running Synode install in-place, in the installation folder (cwd):
      0. since synode.py3 0.8.7, refuse Portfolio 0.8.5 and older, by the installed bin/resource.json's
         jar_ver, with a warning: 0.8.5 is imported into a new installation of 0.8.6 instead, which is then
         upgraded; an older one is upgraded to 0.8.5 first with the archived 0.8.5 upgrader (closed_version_error());
      1. check WEB-INF/settings.json is an installed synode's: absolute volume, installkey cleared,
         rootkey set and no sandbox (installed_settings_error()), not e.g. a package template unpacked
         over it, nor a debugging copy;
         check the new package accepts this upgrade tool: its bin/resource.json upgrader {min}
         (PkgResources.refuses_upgrader()), and the installed version: upgrade_from
         {min, max}, and no downgrade (PkgResources.refuses()); read out of the package, before
         anything is stopped or changed, so a refused upgrade changes nothing;
         Windows: wait until the desktop app (desktop/album_gui.exe) is closed, asking the user
         (installer_api.desktop_running())
      2. stop the 2 services saved in settings.json (Windows services, or Linux systemd units,
         which stay installed); nothing is upgraded if they can't be stopped
      3. back up vol/dictionary.json, vol/*.db (incl. doctree.db), WEB-INF/settings.json, WEB-INF/html-service.json,
         web-dist/private/host.json and, if the desktop is packaged, desktop/settings/app-settings.json
         (the installer's values, InstallerCli.update_clients()) into a dated backup-YYYYMMDD/ folder,
         preserving each file's exact relative sub-path
         (vol = WEB-INF/settings.json's "volume")
         Also kept there, as a reference only (not restored): bin/resource.json, the installed
         package's manifest (or, for packages before it, installer_api.running_resources()).
      4. unpack pkg_path over the current working directory
         (Windows: *.zip; Linux: *.tar.gz, by tar -xf)
      5. copy the backed-up files back, over the package's ones (so the new package doesn't clobber
         local data/config), and verify each copy; except the configuration files the new package's
         bin/resource.json picks (config_picks, semanticshare ConfigPicks), e.g. WEB-INF/html-service.json:
         the package's file, with the installed values of the fields it lists, so new fields, their
         default values and renamed types are the new version's (PkgResources.pick_config()); then
         the installer fills its computed values (InstallerCli.update_htmlsrv()).
         ISSUE upgrade-config-picks (issues/upgrade-config-picks.md)
         Then settings.json's sdocSphinx is this environment's sphinx-build, and html-service's status and
         404 pages are built with it (ISSUE sdoc-sphinx-venv, sdoc.build_pages()).
      6. point the services to the new package's files, by comparing its bin/resource.json with the
         installed one, and restart them:
         Linux: replace the jar each unit file actually starts, if not the new one, whatever the
         installed manifest says (linunits.apply_unit_resources());
         Windows: if the versions changed, reinstall the services with the new names and jars, saved
         in settings.envars (winsrv.apply_winsrv_resources())
      7. Linux: nothing; the upgrade tool is synode.py3 from PyPI, installed by the user before
         upgrading (pip install -U synode.py3), which can be the same version as the package's
         synodepy3. The package's bin/synode_py3-*.whl is not installed. Windows: the upgrade tool
         is the upgrader released with the package (synode-upgrade-<synodepy3>-*.exe), downloaded
         into the installation folder by the user; the package's upgrade.exe is unpacked as
         upgrade.pkg, beside an installed upgrade.exe, and moved by setup-*.
      8. if the desktop is packaged, bind it to this synode: the installer's values are written into its
         settings, as installing does (InstallerCli.update_clients()), whatever config_picks kept, as the
         desktop is installed in the fixed layout, one desktop per synode, <install>/desktop (e.g. a synode
         installed before the desktop was packaged gets the package's app-settings.json, a template with
         no synode, so its volume button is disabled); this binding is to be removed later.
         Then create (or refresh) the synode's shortcuts with the new package's
         desktop/create-shortcut script, so that a synode installed before the shortcuts gets them
         (installer_api.create_desktop_shortcut()); a failure of either only warns.
      No step asks the user. Linux: sudo asks for a password only if it needs one; Windows: installing
      services needs the administrator, asked once (UAC) unless upgrade.exe runs as one.

    Sandbox refresh (sandbox=True, synode-upgrade-srv --sandbox): a sandbox (settings.json's
    "sandbox" set, a debugging copy run in an IDE, see AppSettings.sandbox) gets the package's files,
    e.g. WEB-INF/semantics-*.xml, the same way, keeping its settings.json (sandbox included), html-service.json,
    host.json, dictionary.json and dbs: steps 0, 2, 3 and 4 only, and its configuration files are
    made the same as a real synode's (step 4), so an upgrade can be tried on a sandbox first. It has no services, so steps 1, 5
    and 6 are skipped; stop the sandbox before, start it again after.

    :param pkg_path: path to the update package, zip on Windows, tar.gz on Linux.
    :param sandbox: refresh a sandbox, see above
    """
    if not os.path.isfile(pkg_path):
        print(f'Error: update package not found: {pkg_path}')
        return

    # 0. since synode.py3 0.8.7: Portfolio 0.8.5 and older are not upgraded (0.8.5 is imported into 0.8.6 instead)
    why = closed_version_error(load_resources())
    if why:
        print(f'Warning: {why}\nUpgrade aborted, nothing is changed.', file=sys.stderr)
        return

    cli = InstallerCli()
    cli.load_settings()

    # 1. is WEB-INF/settings.json an installed synode's? The installer saves the volume as an absolute
    #    path, and the synode's first start clears installkey and sets rootkey (AppSettings.save_rt()).
    #    A relative volume is resolved by the synode against WEB-INF but by Volume() against cwd, so the
    #    backup would miss the synode's files; and an installkey would make the synode set up the dbs
    #    again. Such a settings.json is likely a package's template unpacked over the installed one.
    why = installed_settings_error(cli, sandbox)
    if why:
        print(f'Error: {why}\n  The installed one may be found in {web_inf}/{settings_json}-fingerprint, '
              f'written by the synode at its first start, or in a backup-*/ folder.\n'
              f'Upgrade aborted, nothing is changed.', file=sys.stderr)
        return

    # 2. does the new package accept the installed version?
    # PkgResources is an Anson, a dict subclass with no items: always falsy, so test None, never truthiness
    installed = load_resources()
    if installed is None:
        installed = running_resources()
    try:
        pkg_res = read_package_res(pkg_path)
    except Exception as e:
        print(f'Error: cannot read {pkg_path}: {e}\nUpgrade aborted, nothing is changed.', file=sys.stderr)
        return
    if pkg_res is None:
        print(f'Warning: the package has no {resource_json}, its versions are not checked.', file=sys.stderr)
    else:
        why = pkg_res.refuses_upgrader(synodepy3_ver)
        if why:
            # how to get the new tool, see jserv-album/tasks.py package(), SynodeTask.upgrader_name()
            get = ('Download the upgrader released with the package, synode-upgrade-<version>-*.exe, '
                   'into the installation folder and run it from there instead:\n'
                   f'    synode-upgrade-<version>-*.exe {pkg_path}') \
                if os.name == 'nt' else \
                  ('Upgrade the tool first (PyPI), then run it again:\n'
                   '    pip install -U synode.py3\n'
                   f'    synode-upgrade-srv {pkg_path}')
            print(f'Upgrade refused: {why}.\n{get}\nNothing is changed.', file=sys.stderr)
            return
        why = pkg_res.refuses(installed.jar_ver())
        if why:
            print(f'Upgrade refused: {why}.\nNothing is changed.', file=sys.stderr)
            return
        print(f'Upgrading {installed.jar_ver()} -> {pkg_res.jar_ver()}')

    # 3. the desktop app must be closed: Windows can't replace a running desktop/album_gui.exe, and the
    #    unpack would stop half way, leaving a mix of the old and new packages
    while desktop_running():
        print(f'The desktop app is running: {desktop_exe()}\n'
              f'Please close it, then press Enter to check again (q to quit) ...')
        try:
            if input().strip().lower() == 'q':
                raise EOFError
        except EOFError:
            print('Upgrade aborted, nothing is changed.', file=sys.stderr)
            return

    backup_dir = f'backup-{datetime.now().strftime("%Y%m%d")}'

    # 4. stop services (a sandbox has none: stopped by the user, in the IDE)
    sudo, units = None, None
    if sandbox:
        print('Sandbox: no services to stop. Make sure the sandbox is not running.')
    elif Utils.iswindows():
        if not stop_winsrvs():
            return
    else:
        sudo = Sudo()
        try:
            units = stop_sysunits(cli, sudo)
        except PermissionError as e:
            print(e, file=sys.stderr)
        if not units:
            print('Upgrade aborted, nothing is changed.', file=sys.stderr)
            return

    # 2. backup, preserving each file's relative sub-path (basename(basedir)/fname)
    #    under backup_dir
    vol = cli.settings.Volume()
    print(f'Backing up to: {os.path.abspath(backup_dir)}')

    backups = []  # [(orig-path, backup-path), ...]

    def stash(basedir: str, fname: str):
        """
        src = basedir + fname (basedir may be absolute, e.g. vol).
        dst = backup_dir/basename(basedir)/fname, e.g. backup-20260923/vol/dictionary.json
        """
        src = os.path.join(basedir, fname)
        if os.path.isfile(src):
            dst = os.path.join(backup_dir, os.path.basename(os.path.normpath(basedir)), fname)
            Utils.copy_anyway(src, dst, log=True)
            backups.append((src, dst))
        else:
            print(f'Skipped (not found): {src}')

    stash(vol, dictionary_json)
    stash(vol, sys_db)
    stash(vol, syn_db)
    stash(vol, doctree_db)  # semantic-doc's working copy (doctree.jserv's DoctreeDBHelper.dbfile)
    stash(web_inf, settings_json)
    stash(web_inf, html_service_json)
    stash(album_web_dist, web_host_json)
    # the desktop's settings, the installer's values: the new package's app-settings.json picks them
    # (resource.json config_picks), and keeps its own wsagent_jar, the new IPC agent's
    desk_settings = os.path.join(desktop_dir, 'settings')
    if desktop_exe() is not None:
        stash(desk_settings, 'app-settings.json')

    # the installed package's manifest: a reference, not restored (the new package's one replaces it)
    old_res = installed
    if os.path.isfile(resource_json):
        Utils.copy_anyway(resource_json, os.path.join(backup_dir, resource_json), log=True)

    # 3. unpack the update package over cwd
    print(f'Unpacking {pkg_path} to {os.getcwd()} ...')
    unpacked = True
    if Utils.iswindows():
        try:
            with zipfile.ZipFile(pkg_path, 'r') as zf:
                zf.extractall('.')
        except OSError as e:
            # e.g. a file locked by a still running service; restore the backups below as rollback
            unpacked = False
            print(f'Error unpacking {pkg_path}:\n{e}', file=sys.stderr)
    else:
        r = subprocess.run(['tar', '-xf', pkg_path, '-C', '.'], capture_output=True, text=True)
        if r.returncode != 0:
            unpacked = False
            print(f'Error unpacking {pkg_path}:\n{r.stderr}', file=sys.stderr)

    # 4. restore the backed-up files, from their mirrored sub-path back to the original
    #    (also when tar failed, as rollback of a partial extraction);
    #    a file the package picks is its template with the installed values picked (ISSUE upgrade-config-picks)
    picks = pkg_res.config_picks if pkg_res is not None and unpacked else {}
    restored, picked = True, []
    for orig, backed in backups:
        path = os.path.normpath(orig).replace(os.sep, '/')
        if path in picks:
            try:
                kept, skipped = pkg_res.pick_config(path, orig, backed)
                picked.append(path)
                print(f'{path}: the new version\'s, with your {", ".join(kept) or "nothing (none of the fields picked)"}'
                      + (f'; not taken: {", ".join(skipped)}' if skipped else '')
                      + f'. Your previous file: {backed}')
                continue
            except Exception as e:  # the installed file is kept, as before config_picks
                print(f'Error: cannot make {path} of the new version: {e}. Yours is kept.', file=sys.stderr)
        Utils.copy_anyway(backed, orig, log=True)
        if filecmp.cmp(backed, orig, shallow=False):
            print(f'Restored: {orig}')
        else:
            restored = False
            print(f'Error: {orig} is not the same as its backup {backed}', file=sys.stderr)

    # 5. (continued) the values the installer computes, e.g. html-service's port, of settings.json;
    #    the Sphinx of this environment, and html-service's status and 404 pages (ISSUE sdoc-sphinx-venv)
    if f'{web_inf}/{html_service_json}' in picked:
        try:
            InstallerCli.update_htmlsrv(None, cli.settings)
        except Exception as e:  # whatever it is, the services must be started again
            print(f'Error: cannot fill {web_inf}/{html_service_json}: {e}', file=sys.stderr)
    if unpacked:
        try:
            sphinx = sphinx_of_installer(cli.settings.sdocSphinx)
            if sphinx != cli.settings.sdocSphinx:
                # settings.json as plain json: only this value is changed
                st_path = os.path.join(web_inf, settings_json)
                with open(st_path, encoding='utf-8') as f:
                    st = json.load(f)
                st['sdocSphinx'] = cli.settings.sdocSphinx = sphinx
                with open(st_path, 'w', encoding='utf-8') as f:
                    json.dump(st, f, indent=2, ensure_ascii=False)
            why = build_pages(cli.settings, synode_id(cli), pkg_res.jar_ver() if pkg_res is not None else jar_ver)
            if why:
                print(f'Warning: docs can not be built to html, nor published: {why}', file=sys.stderr)
        except Exception as e:
            print(f'Warning: docs can not be built to html, nor published: {e}', file=sys.stderr)

    if sandbox:
        ok = unpacked and restored
        print(f'Sandbox refresh {"complete" if ok else "FAILED"}, settings.json kept (sandbox "{cli.settings.sandbox}"). '
              f'Backup kept at: {os.path.abspath(backup_dir)}')
        return

    # 6. point the services to the new package's files, restart them
    new_res = load_resources() if unpacked else None
    if unpacked and new_res is None:
        print(f'Warning: the package has no {resource_json}, the services are kept as they were.', file=sys.stderr)
    if new_res is not None:
        # also the closed tests' mark that the upgrade tool applies the manifests (.github/closed-test)
        print(f'Applying {resource_json}: ' + ', '.join(
            f'{k} {old_res.versions.get(k)} -> {new_res.versions.get(k)}' for k in ('jar_ver', 'web_ver', 'html_srver')))
    applied = True
    if Utils.iswindows():
        if new_res is not None:
            applied = apply_winsrv_resources(cli, old_res, new_res)
        else:
            applied = restart_wsrvs()
    else:
        if new_res is not None:
            applied = apply_unit_resources(cast(Sudo, sudo), units, new_res)
        for u, st in restart_sysunits(cast(Sudo, sudo), units, ask=False).items():
            print(f'{u}: {st}')

    # 7. the desktop, bound to this synode (the fixed layout, one desktop per synode, <install>/desktop),
    #    so that its volume button is enabled. To be removed with the binding.
    if unpacked and desktop_exe() is not None:
        try:
            cli.update_clients([(Path(desktop_dir), 'settings/app-settings.json')])
        except Exception as e:  # the services are already restarted
            print(f'Warning: cannot bind the desktop to this synode: {e}\n'
                  f'Its synode_id and synode_vol must be this synode\'s: {desktop_dir}/settings/app-settings.json.',
                  file=sys.stderr)

    # 8. (continued) the synode's shortcuts, with the new package's script (an installation before them gets them)
    if unpacked and desktop_exe() is not None:
        try:
            print(create_desktop_shortcut(synode_id(cli)))
        except OSError as e:
            print(f'Warning: {e}\nCreate the shortcuts later with desktop/create-shortcut.'
                  f'{"bat" if Utils.iswindows() else "sh"}.', file=sys.stderr)

    ok = unpacked and restored and applied
    print(f'Update {"complete" if ok else "FAILED"}. Backup kept at: {os.path.abspath(backup_dir)}')
