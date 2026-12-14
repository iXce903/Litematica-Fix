import sys
import tempfile
import time
import unittest
from pathlib import Path
from unittest.mock import patch

import lab


class LabTests(unittest.TestCase):
    def setUp(self):
        directory = tempfile.TemporaryDirectory()
        self.addCleanup(directory.cleanup)
        self.home = lab.managed(Path(directory.name)/'lab')

    def test_plan(self):
        self.assertFalse(lab.select(['README.md', 'assets/lang/zh_cn.json'], '26.2'))
        self.assertEqual(['server'], lab.select(['src/ServuxMixin.java'], '26.2'))
        self.assertEqual(['ui'], lab.select(['src/FixConfigScreen.java'], '26.3'))
        self.assertEqual(['load'], lab.select(['src/SchematicLoads.java'], '26.2'))
        self.assertFalse(lab.select(['render/26.2_26.3/java/Example.java'], '26.1.2'))
        self.assertIn('bench', lab.select(['render/26.2_26.3/java/Example.java'], '26.2'))

    def test_limits(self):
        with self.assertRaises(RuntimeError):
            lab.managed(self.home.parent)
        for path in [self.home, self.home.parent/'other']:
            with self.assertRaises(ValueError):
                lab.clear(self.home, path)

    def test_timeout(self):
        cmd = [sys.executable, '-c', 'import time; time.sleep(60)']
        with self.assertRaises(TimeoutError):
            with lab.isolated_process(cmd, self.home/'log') as proc:
                lab.wait(proc, time.monotonic())
        self.assertFalse(proc.is_running())

    def test_dimension_controls(self):
        fields = 'command delivery handler load read create add packets terrain close gc'.split()
        rest = ' '.join(f'{key}=1.00' for key in fields)
        rows = [f'DIM sample={i} grid={1-i%2} total={i or 999} {rest} section=-1.00' for i in range(11)]
        results = lab.dimension_metrics('\n'.join(rows))
        self.assertEqual(5, results['empty.total_ms'])
        self.assertEqual(6, results['grid.total_ms'])
        self.assertNotIn('grid.section_ms', results)
        with self.assertRaises(RuntimeError):
            lab.dimension_metrics('\n'.join(rows[:-1]))
        with self.assertRaises(RuntimeError):
            lab.dimension_metrics('\n'.join(rows).replace('grid=0', 'grid=1'))

    def test_timings(self):
        stats = lab.metrics('DIM sample=0 grid=1 total=999\nDIM sample=1 grid=0 total=22\n'
                            'DIM sample=2 grid=1 total=300\nDIM sample=4 grid=1 total=400\n'
                            'GRID frames=100 fps=90.5 low1_fps=65.1\nGRID frames=200 fps=200.0\n')
        self.assertEqual(350, stats['dimension_ms'])
        self.assertEqual(200, stats['performance.fps'])
        self.assertEqual(65.1, stats['original.low1_fps'])
        self.assertEqual({'original.fps', 'dimension_ms'}, set(lab.compare(stats, {
            'original.fps': 110, 'dimension_ms': 250, 'performance.fps': 180})))

    def test_restore(self):
        for game in lab.GAMES:
            base = lab.managed(self.home/game)
            template = base/'template/level.dat'
            template.parent.mkdir()
            template.write_bytes(b'clean')
            for _ in range(2):
                lab.prepare(base, {}, game, 'ui')
                world = base/'client/saves/probe/level.dat'
                self.assertEqual(b'clean', world.read_bytes())
                world.write_bytes(b'changed')
                lab.prepare(base, {}, game, None)
                self.assertFalse(world.exists())
                self.assertEqual(b'clean', template.read_bytes())

    def test_retention(self):
        def fail(base, *_):
            (base/'client.log').write_text('probe')
            (base/'client/screenshots').mkdir()
            raise TimeoutError()

        with patch.object(lab, 'launch', fail):
            for _ in range(4):
                with self.assertRaises(TimeoutError):
                    lab.run(self.home, {}, '26.3', 'ui', [], 1)
        results = self.home/'results/26.3'
        self.assertEqual(3, len(list((results/'failures').glob('*/26.3-client.log'))))
        self.assertFalse((self.home/'26.3/client.log').exists())
        self.assertFalse((results/'ui.json').exists())


if __name__ == '__main__':
    unittest.main()
