"""
    Helper for setup environment to build Wheel.

    What to
    -------
    configure version, override by caller's envrionment variables.

    #. invoke make:
        -> export env varialbles, SYNODE_VERSION, JSERV_JAR_VERSION, HTML_JAR_VERSION, WEB_VERSION,
        -> run build.

    #. py -m build:
        -> use default vers in __version__.py & *.bat, build wheel.

    How to
    ------

        invoke build

    Don't directly build with:

        pip install wheel
        python -m build
"""

import os
import sys
from pathlib import Path
from types import LambdaType
from typing import cast

# Debug Note: PyInsertall uses what ever packages in the user's venv, not isolated one like the build module.
from anson.io.odysz.common import Utils, requir_pkg
requir_pkg("build")
requir_pkg("pyinstaller")
requir_pkg("jre-mirror", "0.1.2")
requir_pkg("pillow", "10.0.0")
requir_pkg("qrcode")
requir_pkg("psutil")
requir_pkg("prompt-toolkit", "3.0.52")
requir_pkg("pyside6", ["6.6.0", "6.8.2.1"])
requir_pkg("semantics.py3", "0.6.16")  # SynodeTask.synodepy3_ver(), pkg_res()
requir_pkg("anson.py3", "0.6.6")
requir_pkg("anclient.py3", "0.2.7")

from anson.io.odysz.anson import Anson
from invoke import task, Context
from semanticshare.io.oz.invoke import SynodeTask


ORG = 'ura'
DOMAIN = 'zsu'
'''
Not used?
'''

res_toclean = ['dist', '*egg-info']


@task
def validate(c: Context):
    '''
    When a script is frozen by PyInstaller as the entry point, __file__ no longer points at the script's real
    location on disk — it resolves to a path inside the temp extraction dir (_MEIxxxxxx in onefile mode, or
    the app's install-relative bundle dir in onedir mode). Any __file__ will break.
    :param c: Invoke Context
    :return:
    '''
    print('---------     Synode.py3 Validating    --------------')
    for srcpy in ['src/synodepy3/__main__.py', 'src/synodepy3/prompt.py']:
        with open(srcpy, 'r', encoding='utf-8') as f:
            for lx, line in enumerate(f, start=1):
                if '(__file__)' in line and not line.strip().startswith('#'):
                    Utils.warn('################################################################################\n#')
                    Utils.warn(f'# {srcpy} is supposed to be packaged as an exe entry, but found it is using itself\'s __file__ property.')
                    Utils.warn(f'# This can be an error as the exe is running in a temp environment.\n#')
                    Utils.warn(f'# {lx}:    {line}')
                    input('  Press Enter to continue...')
    

@task(validate)
def config(c, abstask_json: str):
    print('--------------    configuration   ------------------')

    this_directory = os.getcwd()

    taskcfg = cast(SynodeTask, Anson.from_file(abstask_json))

    version_file = os.path.join(this_directory, 'src', 'synodepy3', '__version__.py')
    Utils.update_patterns(version_file, {
        'synode_ver = "[0-9\\.]+"': f'synode_ver = "{taskcfg.version}"',
        'synodepy3_ver = "[0-9\\.]+"': f'synodepy3_ver = "{taskcfg.synodepy3_ver()}"',
        'jar_ver = "[0-9\\.]+"': f'jar_ver = "{taskcfg.version}"',
        'web_ver = "[0-9\\.]+"': f'web_ver = "{taskcfg.web_ver}"',
        'html_srver = "[0-9\\.]+"': f'html_srver = "{taskcfg.html_jar_v}"',
        'desktop_ver = "[0-9\\.]+"': f'desktop_ver = "{taskcfg.desktop_ver}"',
        'ipcagent_ver = "[0-9\\.]+"': f'ipcagent_ver = "{taskcfg.ipcagent_ver}"'
    })

    Utils.update_patterns('pyproject.toml',
                          {'version = "[0-9\\.]+" # ': f'version = "{taskcfg.synodepy3_ver()}" # '})

    # DEV-OPS: the market info (synode.json, registry/dictionary.json) and the org's registration in the
    # central are handled only by the main tasks, jserv-album/tasks.py (config_market(), register_org()),
    # which made the files before this build; building synode.py3 needs them
    for made in [Path('src') / 'synodepy3' / 'synode.json', Path('registry') / 'dictionary.json']:
        if not made.is_file():
            sys.exit(f'{made} is missing: it is made by the main tasks, jserv-album: invoke config --deploy=<task json>')


@task
def build(c: Context, deploy: str):

    config(c, abstask_json = deploy)

    def py():
        return 'py' if os.name == 'nt' else 'python3'

    def rm_dist():
        for res in res_toclean:
            Utils.rm_any(res)
        return None

    buildcmds = [
        ['.', rm_dist if os.name == 'nt' else lambda: print('rm dist/* is ignored in linux - cannot build exe in linux')],
        ['.', f'{py()} -m build'],
        ['.', f'{py()} pyinstallerw.py' if os.name == 'nt' else lambda: print(
            'pyinstallerw.py is ignored in linux - 0.8.0 building is only for Synodes on Posix.')],
    ]
    ''' Debug Note:
        About using venv local packages with
        ['.', f'{py()} -m build --no-isolation']
        --no-isolation can ignore independent environment downloading, avoiding the version
        discrepancy of local packages, but requires PEP 621 support, in setuptools 62 above.
    '''

    print('--------------       building synode.py     ------------------')
    for pth, cmd in buildcmds:
        print('\n', pth, '&&', cmd.__name__ if isinstance(cmd, LambdaType) else cmd)
        if isinstance(cmd, LambdaType):
            cwd = os.getcwd()
            os.chdir(pth)
            cmd = cmd()
            if cmd is not None:
                print(pth, '&&', cmd)
                ret = c.run(f'cd {pth} && {cmd}')
                print('OK:', ret.ok, ret.stderr)
            else:
                print('OK: the cmd requires no further action.')
            os.chdir(cwd)
        else:
            ret = c.run(f'cd {pth} && {cmd}')
            print('OK:', ret.ok, ret.stderr)
    return False


@task
def scp_upload_exe(c: Context, deploy: str='tasks.upload.json'):
    '''
    Upload exe files to host, via scp. (compatible to 3.9)

    @deprecated: The main building is in Windows. No need to upload exe files to Posix building.
    :param c:
    :param deploy:
    :return:
    '''
    taskcfg = cast(SynodeTask, Anson.from_file(deploy))

    ok, err = taskcfg.run_deploycmds(c, verbose=True)

    print(f"Run deploy_cmds, ok: {ok}")
    if not ok:
        print(err)
