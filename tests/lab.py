"""Run isolated, reusable Minecraft probes. Python 3.12+, psutil."""
import argparse
import contextlib
import hashlib
import json
import os
from pathlib import Path
import re
import shutil
import statistics
import subprocess
import time

import psutil

ROOT = Path(__file__).resolve().parents[1]
GAMES = ('26.1.2', '26.2', '26.3')
FULL = ('render', 'load', 'bench', 'server')
FAST_JOBS = ('dimension-fast', 'dimension-visual')
DIMENSIONS = ('dimension', 'dimension-base', 'dimension-no-fade', *FAST_JOBS)
CHECKS = {
    **{name: ('DIM PASS',) for name in DIMENSIONS},
    'ui': ('CONFIG_PROBE PASS',),
    'render': ('CONFIG_PROBE PASS', 'MESH_PROBE deferred six moves settled', 'SETTINGS_PROBE', 'Using shaderpack:'),
    'load': ('DIM PASS', 'LOAD_PROBE split regions', 'CONVERT malformed input rejected', 'CONVERT PASS'),
    'bench': ('GRID limit=260', 'GRID profile=performance'),
    'server': ('fixture unchanged and dedicated server assertions passed', 'deferred move committed'),
}


def select(paths, game):
    jobs = set()
    for name in paths:
        p = Path(name)
        if p.suffix in ('.md', '.txt') or 'lang' in p.parts:
            continue
        if name.startswith('render/') and p.parts[1] != 'common' and game not in p.parts[1].split('_'):
            continue
        if name.startswith('versions/') and p.parts[1] != game:
            continue
        if re.search('Shortcut|Screen|Keyboard', name):
            jobs.add('ui')
        elif 'Servux' in name or name.startswith('tests/src/'):
            jobs.add('server')
        elif re.search('Schematic(Loads|Files|Input|Read|LoadButton)|TileConversions|DimensionFiles', name):
            jobs.add('load')
        elif name.startswith('render/'):
            jobs.update(('render', 'bench', 'load'))
            if 'sync/' in name or 'Placement' in name or 'config/' in name:
                jobs.add('server')
        else:
            jobs.update(FULL)
    if 'render' in jobs:
        jobs.discard('ui')
    return sorted(jobs)


def static_checks():
    keys = {}
    for p in (ROOT / 'src/main/resources').rglob('*.json'):
        data = json.loads(p.read_text(encoding='utf8'))
        if p.parent.name == 'lang':
            keys[p.stem] = data.keys()
    if keys.get('en_us') != keys.get('zh_cn'):
        raise ValueError('en_us / zh_cn keys differ')
    for p in [ROOT/'README.md', ROOT/'tests/README.md', *(ROOT/'docs').glob('*.md')]:
        for link in re.findall(r'\]\(([^)]+)\)', p.read_text(encoding='utf8')):
            if not link.startswith(('http:', 'https:', '#')) and not (p.parent/link.split('#')[0]).exists():
                raise ValueError(f'{p}: missing {link}')


def save(path, data):
    path.parent.mkdir(parents=True, exist_ok=True)
    tmp = path.with_suffix('.tmp')
    tmp.write_text(json.dumps(data, indent=2, ensure_ascii=False), encoding='utf8')
    tmp.replace(path)


def managed(path):
    marker = path/'.probe-owned'
    if not path.exists():
        path.mkdir(parents=True)
        marker.write_text('Litematica-Fix', encoding='ascii')
    if path.is_symlink() or path.is_junction() or not marker.is_file() or marker.read_text() != 'Litematica-Fix':
        raise RuntimeError(f'Unmanaged directory: {path}')
    return path


def clear(base, item):
    # Only dispose of generated children inside an explicitly marked sandbox.
    managed(base)
    if not item.resolve().is_relative_to(base.resolve()) or item.resolve() == base.resolve():
        raise ValueError(item)
    if item.is_symlink() or item.is_junction():
        raise ValueError(item)
    if item.is_dir():
        shutil.rmtree(item)
    elif item.exists():
        item.unlink()


@contextlib.contextmanager
def lock(folder):
    # The OS releases the advisory lock even if the runner is interrupted.
    with (folder/'runner.lock').open('a+b') as f:
        f.seek(0)
        if os.name == 'nt':
            import msvcrt
            msvcrt.locking(f.fileno(), msvcrt.LK_NBLCK, 1)
        else:
            import fcntl
            fcntl.flock(f, fcntl.LOCK_EX | fcntl.LOCK_NB)
        yield


def process(args, log):
    wrapper = ROOT / ('gradlew.bat' if os.name == 'nt' else 'gradlew')
    return isolated_process([str(wrapper), '--no-daemon', '--console=plain', *args], log)


@contextlib.contextmanager
def isolated_process(command, log):
    with log.open('wb') as stream:
        proc = psutil.Popen(command, cwd=ROOT, stdout=stream, stderr=subprocess.STDOUT)
        try:
            yield proc
        finally:
            if proc.poll() is None:
                # No shared daemon. Never match unrelated processes by executable name.
                group = [proc] + proc.children(recursive=True)
                for child in reversed(group):
                    with contextlib.suppress(psutil.NoSuchProcess):
                        child.kill()
                psutil.wait_procs(group, timeout=10)


def wait(proc, deadline, ready=None, peer=None):
    while proc.poll() is None:
        if ready and ready.is_file():
            return
        if peer and peer.poll() is not None and peer.returncode:
            raise RuntimeError('Server exited early')
        if time.monotonic() >= deadline:
            raise TimeoutError('Scenario timed out')
        time.sleep(.5)
    if ready or proc.returncode:
        raise RuntimeError(f'Gradle exit {proc.returncode}')


def metrics(text):
    result = {}
    for i, row in enumerate(re.findall(r'GRID frames=.*', text)):
        key = ('original', 'performance')[i]
        for name, value in re.findall(r'(\w+)=([\d.]+)', row):
            if name != 'frames':
                result[f'{key}.{name}'] = float(value)
    for key, pattern in {
        'first_visible_ms': r'LOAD_PROBE first_visible_ms=([\d.]+)',
        'ready_ms': r'LOAD_PROBE ready_ms=([\d.]+)',
        'dimension_ms': r'DIM sample=[1-9]\d* grid=1 total=([\d.]+)',
        'cold_ms': r'CONVERT round=0 .*?total_ms=([\d.]+)',
        'warm_ms': r'CONVERT round=1 .*?total_ms=([\d.]+)',
    }.items():
        values = list(map(float, re.findall(pattern, text)))
        if values:
            result[key] = statistics.median(values)
    return result


def check_terrain(folder):
    from PIL import Image, ImageChops, ImageStat

    def terrain(path):
        with Image.open(path) as image:
            if image.size != (854, 480):
                raise RuntimeError(f'Unexpected frame size {image.size}')
            # Exclude the chat, hand and HUD. Compare a fixed downward camera with a settled frame.
            return image.crop((160, 130, 660, 300)).convert('RGB')

    worst = 0
    for world in ('nether', 'overworld'):
        for sample in (1, 2):
            reference = terrain(folder/f'{world}{sample}-10.png')
            if max(ImageStat.Stat(reference).stddev) < 6:
                raise RuntimeError(f'No terrain detail in {world}{sample}')
            for frame in range(10):
                path = folder/f'{world}{sample}-{frame}.png'
                current = terrain(path)
                delta = ImageStat.Stat(ImageChops.difference(current, reference))
                worst = max(worst, max(delta.mean))
                # A half-missing Nether roof is dark like bedrock, but has no texture.
                blank = any(max(ImageStat.Stat(current.crop((x, 0, x+100, 170))).stddev) < 6
                            for x in range(0, 500, 100))
                if max(delta.mean) > 30 or blank:
                    raise RuntimeError(f'Terrain differs in {path.name}: {delta.mean}')
    print(f'Terrain check passed: 40 frames, maximum mean channel difference {worst:.2f}', flush=True)


def dimension_metrics(text):
    rows = [dict(re.findall(r'(\w+)=(-?[\d.]+)', line))
            for line in text.splitlines() if line.startswith('DIM sample=')]
    if [(int(r['sample']), int(r['grid'])) for r in rows] != [(i, 1-i%2) for i in range(11)]:
        raise RuntimeError('Incomplete or out-of-order dimension samples')
    values = {}
    for grid, prefix in [('0', 'empty'), ('1', 'grid')]:
        for key in ('total','command','delivery','handler','load','read','create','add','packets','terrain','close','gc','section'):
            samples = [float(r[key]) for r in rows[1:] if r['grid'] == grid]
            # 26.1.2 polls directly and has no section callback.
            if key == 'section' and min(samples) < 0:
                continue
            values[f'{prefix}.{key}_ms'] = statistics.median(samples)
    return values


def compare(new, old):
    warnings = {}
    for key, now in new.items():
        before = old.get(key)
        if not before or key.endswith(('gc_count', 'heap_mib')):
            continue
        change = now / before - 1
        if (change < -.10 if key.endswith('fps') else change > .15):
            warnings[key] = f'{change:+.1%}'
    return warnings


def prepare(base, cfg, game, job):
    client = base/'client'
    server = base/'server'
    for folder in (client, server):
        folder.mkdir(exist_ok=True)
        for name in ('logs', 'crash-reports', 'screenshots', 'saves', 'config', 'data', 'debug-profile.json',
                     'options.txt', 'shaderpacks', 'schematics', 'mods', 'usercache.json'):
            clear(base, folder/name)
    clear(base, base/'exchange')
    clear(base, server/f'fix002-{game}-fixed')
    if job and job != 'server' and (base/'template/level.dat').is_file():
        shutil.copytree(base/'template', client/'saves/probe', ignore=shutil.ignore_patterns('session.lock'))
    if job == 'server':
        for name in ('server.properties', 'eula.txt'):
            shutil.copyfile(Path(cfg['serverTemplate'])/name, server/name)
        template = Path(cfg['serverTemplate'])/'world-template'/game
        if (template/'level.dat').is_file():
            shutil.copytree(template, server/f'fix002-{game}-fixed', ignore=shutil.ignore_patterns('session.lock'))
    if job == 'render':
        pack = Path(cfg['shaderpack'])
        (client/'shaderpacks').mkdir()
        shutil.copyfile(pack, client/'shaderpacks'/pack.name)
        (client/'config').mkdir()
        (client/'config/iris.properties').write_text('enableShaders=true\nshaderPack='+pack.name+'\n')


def launch(base, cfg, game, job, args, deadline):
    client = base/'client'
    deps = Path(cfg['dependencies'])
    common = [f'-Pgame={game}', *args]
    if game != '26.3' and cfg.get('mirror'):
        common += ['-I', str(ROOT/'tests/mojang-mirror.init.gradle'), '-Dprobe.mojangMirror='+cfg['mirror']]
    if job == 'server':
        common += [f'-PtestRoot={base}', '-PrunId=fixed', f'-PserverDirectory={base}/server',
                   f'-PclientDirectory={client}', f'-PupstreamJars={deps}']
        exchange = base/'exchange'/game/'fixed'
        with process(['-p','tests','runServer','-Pdedicated',*common], base/'server.log') as srv:
            wait(srv, deadline, exchange/'ready')
            mode = ['-Pscenario=cold','-PretryHandshake'] if game == '26.3' else ['-Pscenario=patched']
            with process(['-p','tests','runClient',*mode,*common], base/'client.log') as cli:
                wait(cli, deadline, peer=srv)
            wait(srv, deadline)
        if not (exchange/'verified').exists() or 'sync=off nested=2' not in (base/'server.log').read_text(errors='replace'):
            raise RuntimeError('Missing dedicated server assertions')
    else:
        common += [f'-PupstreamJars={deps}', f'-PtestInstance={client}', '-PfixedWindow']
        if (client/'saves/probe/level.dat').is_file():
            common.append('-PrestoreWorld')
        if job == 'render':
            common += ['-PconfigAfterRender', '-ParmorFixture='+cfg['armor'], f"-PshaderMods={cfg['shaderMods']}/{game}"]
        elif job in DIMENSIONS:
            common += ['-PloadChecks','-PdimensionRounds=5']
            if job == 'dimension-visual':
                common.append('-PdimensionVisual')
            if job in FAST_JOBS:
                common.append('-PfastDimension')
            if job == 'dimension-base':
                common.append('-PwithoutFix')
            if job == 'dimension-no-fade':
                common.append('-PnoFade')
        elif job == 'load':
            common += ['-Psuite','-PloadChecks','-PrepeatLoad','-PdimensionRounds=5','-PconversionFixture='+cfg['storage']]
        else:
            common += ['-Pbench' if job == 'bench' else '-PconfigChecks']
        with process(['-p','tests/render','runClient',*common], base/'client.log') as cli:
            wait(cli, deadline)
    text = (base/'client.log').read_text(encoding='utf8', errors='replace')
    for check in CHECKS[job]:
        if check not in text:
            raise RuntimeError('Missing '+check)
    values = metrics(text)
    if job in DIMENSIONS:
        if job in FAST_JOBS and 'DIM fast=true' not in text:
            raise RuntimeError('Fast transition not enabled')
        if job == 'dimension-no-fade' and 'DIM fade=0.0' not in text:
            raise RuntimeError('Fade setting not applied')
        values = dimension_metrics(text)
        if job == 'dimension-visual':
            if 'DIM exploration fade verified' not in text:
                raise RuntimeError('Missing exploration check')
            check_terrain(client/'screenshots')
    if job == 'server' and game == '26.3' and 'metadata recovered before paste' not in text:
        raise RuntimeError('Missing handshake recovery')
    if job == 'load' and len(values) != 5:
        raise RuntimeError(f'Missing timing samples: {values}')
    if job == 'ui' and not (base/'template').exists():
        # UI checks only interact with settings. Snapshot after the game has fully stopped.
        world, = (client/'saves').glob('render-*/level.dat')
        world.parent.rename(base/'template')
    if job == 'bench' and ('performance.low1_fps' not in values or text.count('resolution=854x480') != 2):
        raise RuntimeError('Incomplete benchmark')
    return values


def run(home, cfg, game, job, flags, timeout):
    base = managed(home/game)
    results = home/'results'/game
    summary = results/(job+'.json')
    print(game, job, flush=True)
    start = time.monotonic()
    try:
        prepare(base, cfg, game, job)
        restored = (base/'client/saves/probe/level.dat').exists()
        values = launch(base, cfg, game, job, flags, start+timeout)
        old = json.loads(summary.read_text()) if summary.exists() else {}
        patch = (ROOT/'mod.version').read_text().strip()
        jar = ROOT/'dist'/f'litematica-fix-{patch}+mc{game}.jar'
        digest = None if job == 'dimension-base' else hashlib.sha256(jar.read_bytes()).hexdigest()
        context = {'restored': restored, 'game': game, 'job': job}
        if job in DIMENSIONS:
            context['fixture'] = hashlib.sha256((ROOT/'tests/fixtures/grid-256.litematic').read_bytes()).hexdigest()
        if job == 'load':
            with open(cfg['storage'], 'rb') as file:
                context['fixture'] = hashlib.file_digest(file, 'sha256').hexdigest()
        match = old.get('context') == context
        warnings = compare(values, old['metrics']) if match else {}
        save(summary, {'date': time.strftime('%Y-%m-%d %H:%M:%S'), 'seconds': round(time.monotonic()-start, 1),
                       'context': context, 'jar': digest, 'compared_to': old.get('jar') if match else None,
                       'metrics': values, 'regressions': warnings})
        print('PASS', values, 'regressions', warnings, flush=True)
    except BaseException as exc:
        archive = results/'failures'/f'{time.time_ns()}-{job}'
        archive.mkdir(parents=True)
        (archive/'error.txt').write_text(str(exc), encoding='utf8')
        for path in (base/'client.log', base/'server.log', base/'client/screenshots',
                     base/'client/crash-reports', base/'server/crash-reports'):
            if path.exists():
                path.rename(archive/(path.parent.name+'-'+path.name))
        for path in sorted(archive.parent.glob('[0-9]*-*'))[:-3]:
            clear(home, path)
        print('Failure details', archive, flush=True)
        raise
    finally:
        for path in (base/'client.log', base/'server.log'):
            clear(base, path)
        prepare(base, cfg, game, None)


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument('suite', choices=['auto','full','static',*CHECKS])
    parser.add_argument('--game', choices=GAMES, action='append')
    parser.add_argument('--config', type=Path, default=ROOT/'.local/lab.json')
    parser.add_argument('--offline', action='store_true')
    parser.add_argument('--skip-build', action='store_true')
    parser.add_argument('--timeout', type=int, default=600)
    parser.add_argument('--base', default='HEAD')
    parser.add_argument('--plan', action='store_true')
    opts = parser.parse_args()
    static_checks()
    changes = []
    if opts.suite == 'auto':
        for args in (['diff','--no-renames','--name-only',opts.base,'--'], ['ls-files','--others','--exclude-standard']):
            changes += subprocess.check_output(['git',*args], cwd=ROOT, encoding='utf8').splitlines()
    plan = {}
    if opts.suite in FAST_JOBS and opts.game and set(opts.game) != {'26.3'}:
        parser.error('Fast transitions require 26.3')
    for game in opts.game or (('26.3',) if opts.suite in FAST_JOBS else GAMES):
        jobs = {'full': FULL, 'static': (), 'auto': select(changes, game)}.get(opts.suite, [opts.suite])
        if jobs:
            plan[game] = jobs
    print('Static checks passed.', plan, flush=True)
    if opts.plan or not plan:
        return
    cfg = json.loads(opts.config.read_text(encoding='utf-8-sig'))
    home = managed(Path(cfg['root']).absolute())
    flags = ['--offline'] if opts.offline else []
    with lock(home):
        if not opts.skip_build and opts.suite != 'dimension-base':
            build = [*flags, '-PupstreamJars='+cfg['dependencies'], *[f':{g}:collectProbeJar' for g in plan]]
            with process(build, home/'build.log') as proc:
                wait(proc, time.monotonic()+opts.timeout)
            clear(home, home/'build.log')
        for game, jobs in plan.items():
            for job in jobs:
                run(home, cfg, game, job, flags, opts.timeout)


if __name__ == '__main__':
    main()
