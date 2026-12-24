import base64
import copy
import hashlib
import json
from pathlib import Path
import tempfile
import time
from types import SimpleNamespace
import unittest
from unittest.mock import patch
import studio_upgrade as tool


class SiblingLayoutTest(unittest.TestCase):
    SOURCE = 'jar/src/main/java/example/Order.java'

    def setUp(self):
        workspace = tempfile.TemporaryDirectory()
        self.addCleanup(workspace.cleanup)
        self.root = Path(workspace.name)
        self.write('pom.xml', '<project/>')
        self.write('jar/pom.xml', '<project/>')
        self.write(tool.LAYOUT, 'formatVersion=2\nmodule=orders\nownership=studio\napplicationRoot=.\n')
        self.write(tool.MODEL, '{"version":"V3.3.9","flows":[]}')
        self.write(self.SOURCE, 'import javax.jms.Message;\r\nclass Order {}\r\n')
        self.write('config/orders.properties', 'orders.enabled=true')
        self.write('jar/src/test/resources/orders-override.properties', 'orders.enabled=false')

    def write(self, name, text):
        path = self.root / name
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_bytes(text.encode('utf-8'))

    def run_build(self, command, project, log, timeout):
        self.assertEqual(self.root, project)
        self.assertEqual(['mvn', '-B', '-V', 'clean', 'verify'], command)
        self.write('jar/target/surefire-reports/TEST-Order.xml',
                   '<testsuite><testcase classname="Order" name="receives"/></testsuite>')
        self.write('jar/persistence/ESB/manifest/runtime.txt', log.parent.name)
        return 0

    def verify(self, name, expected=0, build=None):
        args = SimpleNamespace(project=self.root, report=name, maven='mvn', maven_arg=[], timeout=1)
        with patch.object(tool, 'execute', side_effect=build or self.run_build), patch.object(tool.time, 'time_ns', return_value=0):
            self.assertEqual(expected, tool.verify(args))
        return json.loads((self.root / name / 'report.json').read_text())

    def test_verification_and_comparison_accept_only_reviewed_application_imports(self):
        before = self.verify('migration-before')
        self.assertEqual('jar/surefire-reports/Order/receives', before['tests'][0]['id'])
        changes = []
        for name, text in [(tool.MODEL, '{"version":"V4.1.6","flows":[]}'),
                           (self.SOURCE, 'import jakarta.jms.Message;\r\nclass Order {}\r\n')]:
            old = (self.root / name).read_bytes()
            self.write(name, text)
            changes.append(dict(path=str(name).replace('\\', '/'), before=base64.b64encode(old).decode(),
                                after=base64.b64encode(text.encode()).decode()))
        self.write('jar/pom.xml', '<project><!-- target dependencies --></project>')
        self.write('generated/src/main/java/Application.java', 'regenerated')
        self.write('config/local/local-execution-overrides.properties', 'private=true')
        after = self.verify('migration-after')
        plan = dict(changes=changes, updateUserImports=True)
        self.write('plan.json', json.dumps(plan))
        args = SimpleNamespace(before=self.root / 'migration-before/report.json',
                               after=self.root / 'migration-after/report.json',
                               plan=self.root / 'plan.json', report=self.root / 'migration-comparison')
        self.assertEqual(0, tool.compare(args))
        self.assertIn('Approved plan changes: ' + self.SOURCE, (args.report / 'report.md').read_text())
        self.assertEqual('FAIL', tool.comparison(before, after)['status'])
        self.assertEqual('FAIL', tool.comparison(before, after, dict(plan, updateUserImports=False))['status'])
        with self.assertRaisesRegex(ValueError, 'same Studio project layout'):
            tool.comparison(before, dict(after, developerRoot='jar/user'), plan)
        nested = dict(changes=[dict(changes[0], path='jar/' + tool.MODEL.as_posix()), changes[1]])
        with self.assertRaisesRegex(ValueError, 'one saved model'):
            tool.comparison(before, after, nested)
        self.write(self.SOURCE, 'import jakarta.jms.Message;\r\nclass Order { int changed; }\r\n')
        self.assertEqual('FAIL', tool.comparison(before, self.verify('edited'), plan)['status'])

    def test_legacy_adoption_keeps_its_original_file_names(self):
        (self.root / tool.LAYOUT).unlink()
        self.write(tool.LEGACY_LAYOUT, 'module=orders\nownership=adopted\n')
        self.write(tool.LEGACY_FLOW_OWNERS, '{"flows":[]}')
        protected = self.verify('legacy')['userSourceHashes']
        self.assertIn(tool.LEGACY_LAYOUT.as_posix(), protected)
        self.assertIn(tool.LEGACY_FLOW_OWNERS.as_posix(), protected)
        self.assertNotIn(tool.LAYOUT.as_posix(), protected)

    def test_conflicting_or_orphaned_ownership_files_stop_verification(self):
        self.write(tool.LEGACY_FLOW_OWNERS, '{"flows":[]}')
        with self.assertRaisesRegex(ValueError, 'conflicting'):
            tool.sources(self.root)
        (self.root / tool.LAYOUT).unlink()
        with self.assertRaisesRegex(ValueError, 'Restore'):
            tool.sources(self.root)

    def test_adopted_workspace_protects_developer_inputs_and_tests(self):
        self.write(tool.LAYOUT, 'formatVersion=2\nmodule=orders\nownership=adopted\napplicationRoot=.\n')
        self.write(tool.FLOW_OWNERS, '{"flows":[]}')
        self.write('jar/src/main/resources/custom.xml', '<settings/>')
        self.write('jar/src/test/java/OrderTest.java', 'test')
        self.write('generated/src/test/java/Verification.java', 'baseline')
        self.write('user-flow-tests/src/test/java/BusinessTest.java', 'scenario')
        self.write('jar/.ikasan-studio-application', 'old marker')
        self.assertEqual(self.root, tool.application_root(self.root))
        expected = {tool.LAYOUT.as_posix(), tool.FLOW_OWNERS.as_posix(), self.SOURCE, 'config/orders.properties',
                    'jar/src/main/resources/custom.xml', 'jar/src/test/resources/orders-override.properties',
                    'jar/src/test/java/OrderTest.java', 'generated/src/test/java/Verification.java',
                    'user-flow-tests/src/test/java/BusinessTest.java'}
        self.assertEqual(expected, set(self.verify('baseline')['userSourceHashes']))

        def edit_inputs(*args):
            for path in expected:
                self.write(path, 'unexpected change')
            return self.run_build(*args)

        result = self.verify('mutated', expected=1, build=edit_inputs)
        failed = [check for check in result['checks'] if check['status'] == 'FAIL']
        self.assertEqual(1, len(failed))
        self.assertEqual(expected, set(failed[0]['detail'].split(', ')))

    def test_missing_application_pom_and_unsafe_report_paths_stop_before_maven(self):
        with patch.object(tool, 'execute') as execute:
            args = SimpleNamespace(project=self.root, maven='mvn', maven_arg=[], timeout=1)
            for path in ('jar/src/main/reports', 'jar/target/report', 'config/local/report', 'generated/report'):
                args.report = path
                with self.subTest(path=path), self.assertRaisesRegex(ValueError, 'Keep reports outside'):
                    tool.verify(args)
            (self.root / 'jar/pom.xml').unlink()
            args.report = 'missing-pom'
            with self.assertRaisesRegex(ValueError, 'jar/pom.xml'):
                tool.verify(args)
            execute.assert_not_called()


class UpgradeTest(unittest.TestCase):
    def test_nested_layout_protects_user_files_and_excludes_generated_main_sources(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            files = {
                'jar/.ikasan-studio-application': 'formatVersion=1',
                'jar/user/src/main/java/Order.java': 'business code',
                'jar/user/notes.txt': 'developer notes',
                'jar/generated/src/main/java/Application.java': 'generated code',
                'jar/generated/src/test/java/Verification.java': 'verification test',
                'jar/user-flow-tests/src/test/java/OrdersTest.java': 'flow test',
            }
            for name, text in files.items():
                path = root / name
                path.parent.mkdir(parents=True, exist_ok=True)
                path.write_text(text)
            self.assertEqual(root / 'jar', tool.application_root(root))
            self.assertEqual({
                'jar/user/src/main/java/Order.java', 'jar/user/notes.txt',
                'jar/generated/src/test/java/Verification.java',
                'jar/user-flow-tests/src/test/java/OrdersTest.java',
            }, set(tool.sources(root)))

    def test_native_model_version_and_conservative_comparison(self):
        before = {'modelFormat': 'ikasan-studio-documents', 'formatVersion': 1,
                  'module': {'name': 'orders', 'version': 'app-2', 'ikasanVersion': '3.3.9', 'flows': []},
                  'configuration': [], 'studio': {'metaPack': 'V3.3.9', 'properties': {}, 'flows': {}}}
        after = copy.deepcopy(before)
        after['module']['ikasanVersion'] = '4.1.6'
        after['studio']['metaPack'] = 'V4.1.6'
        self.assertEqual('V3.3.9', tool.model_version(before))
        self.assertEqual('V4.1.6', tool.model_version(after))
        self.assertEqual(tool.normalized(before), tool.normalized(after))
        after['module']['version'] = 'app-3'
        self.assertNotEqual(tool.normalized(before), tool.normalized(after))
        self.assertEqual('V3.3.9', tool.model_version({'version': 'V3.3.9'}))

    def test_v5_update_preserves_application_version_types_settings_and_sources(self):
        before = self.report()
        before.update(version='V5.1.0', model={
            'modelFormat': 'ikasan-studio-documents',
            'module': {'ikasanVersion': '5.1.0', 'version': 'app-2', 'flows': [{'fromType': 'javax.jms.Message'}]},
            'studio': {'metaPack': 'V5.1.0', 'metaPackRevision': '1.0.15', 'port': 8080}})
        after = copy.deepcopy(before)
        after['version'] = 'V5.2.1'
        after['model']['module']['ikasanVersion'] = '5.2.1'
        after['model']['studio'].update(metaPack='V5.2.1', metaPackRevision='1.0.0')
        self.assertEqual('PASS', tool.comparison(before, after)['status'])
        self.assertEqual(25, tool.comparison(before, after)['javaEnvironment']['After']['minimum'])
        self.assertNotEqual('PASS', tool.comparison(after, before)['status'])
        for section, field, value in [('module', 'version', 'app-3'), ('module', 'ikasanVersion', '5.1.0'),
                                      ('studio', 'port', 8081), ('module', 'flows', [{'fromType': 'jakarta.jms.Message'}])]:
            with self.subTest(field=field):
                changed = copy.deepcopy(after)
                changed['model'][section][field] = value
                self.assertNotEqual('PASS', tool.comparison(before, changed)['status'])
        after['userSourceHashes']['user/src/Order.java'] = 'def'
        self.assertNotEqual('PASS', tool.comparison(before, after)['status'])

    def test_v5_plan_cannot_authorize_developer_import_edits(self):
        before, after = self.report(), self.report()
        path = 'jar/src/main/java/Converter.java'
        model_change = {'path': tool.MODEL.as_posix()}
        source_change = {'path': path}
        for report, phase, version, source in [(before, 'before', 'V5.1.0', b'import javax.jms.Message;'),
                                               (after, 'after', 'V5.2.1', b'import jakarta.jms.Message;')]:
            report.update(version=version, developerRoot='jar', model={'version': version, 'flows': []},
                          userSourceHashes={path: hashlib.sha256(source).hexdigest()})
            model_change[phase] = base64.b64encode(json.dumps(report['model']).encode()).decode()
            source_change[phase] = base64.b64encode(source).decode()
        plan = {'updateUserImports': True, 'changes': [model_change, source_change]}
        self.assertEqual('FAIL', tool.comparison(before, after, plan)['status'])

    def test_v5_compiler_diagnostic_points_to_java_25(self):
        for version in ('V5.1.0', 'V5.2.1'):
            diagnostics = tool.build_diagnostics('release version 25 not supported', version)
            self.assertIn('JDK 25', diagnostics[0]['fix'])

    def test_report_timestamps_preserve_original_verification_times(self):
        before = self.report(); after = copy.deepcopy(before)
        before['verifiedAt'] = '2026-09-26T12:00:00+00:00'
        after['verifiedAt'] = '2026-09-26T13:00:00+00:00'
        after.update(version='V4.1.6', model={'version': 'V4.1.6', 'flows': []})
        with tempfile.TemporaryDirectory() as tmp:
            directory = Path(tmp)
            for report in (dict(before, checks=[]), tool.comparison(before, after)):
                tool.save(directory, report)
                markdown = (directory/'report.md').read_text()
                self.assertIn('Report generated at (UTC):', markdown)
                self.assertIn(before['verifiedAt'], markdown)
                self.assertIn('reportGeneratedAt', json.loads((directory/'report.json').read_text()))
            self.assertIn(after['verifiedAt'], markdown)

    def test_jms_failure_explains_import_migration_choice(self):
        diagnostics = tool.build_diagnostics('package javax.jms does not exist', 'V4.1.6')
        self.assertIn('--update-user-imports true', diagnostics[0]['fix'])
        self.assertIn('updateUserImports=false', diagnostics[0]['fix'])
        self.assertEqual([], tool.build_diagnostics('package javax.jms does not exist', 'V3.3.9'))

    def test_same_version_comparison_explains_unapplied_target(self):
        before = self.report(); after = copy.deepcopy(before)
        target = dict(before['model'], version='V4.1.6')
        plan = {'changes': [{'path': tool.MODEL.as_posix(),
            'before': base64.b64encode(json.dumps(before['model']).encode()).decode(),
            'after': base64.b64encode(json.dumps(target).encode()).decode()}]}
        report = tool.comparison(before, after, plan)
        failures = {c['name']: c for c in report['checks'] if c['status'] == 'FAIL'}
        self.assertEqual(2, len(failures))
        self.assertIn('Recorded before: V3.3.9; recorded after: V3.3.9', failures['Supported version change']['detail'])
        mismatch = failures['Model structure and settings preserved']
        self.assertIn('After model does not match', mismatch['detail'])
        self.assertIn('expected V4.1.6', mismatch['detail'])
        self.assertIn('Confirm apply completed', mismatch['guidance'])

    def report(self):
        return dict(format=tool.FORMAT, status='PASS', version='V3.3.9', model={'version':'V3.3.9','flows':[]},
                    userSourceHashes={'user/src/Order.java':'abc'}, command=['mvn','-B','clean','verify'],
                    tests=[dict(id='user/testOne',status='PASS')])
    def test_comparison_rejects_lost_tests_and_sources(self):
        before=self.report(); after=copy.deepcopy(before)
        after.update(version='V4.1.6',model={'version':'V4.1.6','flows':[]})
        self.assertEqual('PASS',tool.comparison(before,after)['status'])
        after['tests']=[]
        self.assertEqual('FAIL',tool.comparison(before,after)['status'])
        after['tests']=before['tests'];after['userSourceHashes']={}
        self.assertEqual('FAIL',tool.comparison(before,after)['status'])
    def test_comparison_does_not_hide_description_changes(self):
        self.assertNotEqual(tool.normalized({'description':'javax.jms.Message'}),tool.normalized({'description':'jakarta.jms.Message'}))
    def test_stale_and_skipped_reports_are_not_successful_execution(self):
        with tempfile.TemporaryDirectory() as tmp:
            project=Path(tmp);report=project/'user/target/surefire-reports/TEST-example.xml'
            report.parent.mkdir(parents=True)
            report.write_text('<testsuite><testcase classname="A" name="one"><skipped/></testcase></testsuite>')
            self.assertEqual([],tool.test_reports(project,time.time_ns()+1_000_000_000))
            self.assertEqual('SKIP',tool.test_reports(project,0)[0]['status'])
    def test_verify_records_incomplete_when_maven_runs_no_tests(self):
        with tempfile.TemporaryDirectory() as tmp:
            project=Path(tmp);(project/'user').mkdir();(project/'pom.xml').write_text('<project/>')
            (project/tool.MODEL).parent.mkdir(parents=True);(project/tool.MODEL).write_text('{"version":"V3.3.9"}')
            args=SimpleNamespace(project=project,report='migration-before',maven='mvn',maven_arg=[],timeout=1)
            with patch.object(tool,'execute',return_value=0): self.assertEqual(2,tool.verify(args))
            report=json.loads((project/'migration-before/report.json').read_text())
            self.assertEqual('INCOMPLETE',report['status'])
            self.assertEqual('Maven completed successfully (exit code 0).', report['checks'][0]['detail'])
    def test_verify_reports_failed_maven_even_if_a_test_passed(self):
        with tempfile.TemporaryDirectory() as tmp:
            project=Path(tmp);(project/'user').mkdir();(project/'pom.xml').write_text('<project/>')
            (project/tool.MODEL).parent.mkdir(parents=True);(project/tool.MODEL).write_text('{"version":"V3.3.9"}')
            args=SimpleNamespace(project=project,report='migration-before',maven='mvn',maven_arg=[],timeout=1)
            with patch.object(tool,'execute',return_value=1),patch.object(tool,'test_reports',return_value=[dict(id='A',status='PASS')]):
                self.assertEqual(1,tool.verify(args))
    def test_exact_plan_allows_only_its_expected_model(self):
        before=self.report();after=copy.deepcopy(before)
        after.update(version='V4.1.6',model={'version':'V4.1.6','flows':[], 'newDefault':True})
        plan={'changes':[{'path':tool.MODEL.as_posix(),
              'before':base64.b64encode(json.dumps(before['model']).encode()).decode(),
              'after':base64.b64encode(json.dumps(after['model']).encode()).decode()}]}
        self.assertEqual('FAIL',tool.comparison(before,after)['status'])
        self.assertEqual('PASS',tool.comparison(before,after,plan)['status'])
        after['model']['flows']=[{'name':'unexpected'}]
        self.assertEqual('FAIL',tool.comparison(before,after,plan)['status'])
    def test_report_cannot_be_deleted_by_maven_clean(self):
        with tempfile.TemporaryDirectory() as tmp:
            project=Path(tmp);(project/'user').mkdir();(project/'pom.xml').write_text('<project/>')
            (project/tool.MODEL).parent.mkdir(parents=True);(project/tool.MODEL).write_text('{"version":"V3.3.9"}')
            args=SimpleNamespace(project=project,report='target/migration-before',maven='mvn',maven_arg=[],timeout=1)
            with self.assertRaises(ValueError): tool.verify(args)
    def test_additional_module_tests_are_protected(self):
        with tempfile.TemporaryDirectory() as tmp:
            root=Path(tmp);f=root/'integration/src/test/java/Acceptance.java';f.parent.mkdir(parents=True);f.write_text('test')
            old=tool.sources(root);f.write_text('changed');self.assertNotEqual(old,tool.sources(root))

    def test_jdk_guidance_uses_recorded_maven_not_current_environment(self):
        findings = tool.build_diagnostics('Java version: 11.0.25, vendor: Example', 'V4.1.6')
        self.assertIn('JDK 17', findings[0]['problem'])
        self.assertIn('JAVA_HOME', findings[0]['fix'])
        self.assertEqual([], tool.build_diagnostics('Java version: 17.0.12, vendor: Example', 'V4.1.6'))
        self.assertEqual([], tool.build_diagnostics('', 'V4.1.6'))

    def test_legacy_build_failure_is_explained_without_inventing_jdk(self):
        before = self.report(); after = copy.deepcopy(before)
        after.update(version='V4.1.6', status='FAIL', tests=[], checks=[tool.check('Maven build and verification', False, 'exit 1')])
        after['diagnostics'] = tool.build_diagnostics('package javax.xml.bind.annotation does not exist', 'V4.1.6')
        result = tool.comparison(before, after)
        self.assertIn('not recorded', result['javaEnvironment']['After']['actual'])
        self.assertIn('Maven build', result['checks'][1]['detail'])
        with tempfile.TemporaryDirectory() as tmp:
            tool.save(Path(tmp), result)
            text = (Path(tmp)/'report.md').read_text()
            self.assertIn('jakarta.xml.bind.annotation', text)
            self.assertIn('compilation may have prevented tests', text)
            for c in result['checks']:
                if c['status'] != 'PASS': self.assertIn('### '+c['name'], text)

    def test_maven_version_banner_does_not_change_test_command_comparison(self):
        before = self.report(); after = copy.deepcopy(before)
        after.update(version='V4.1.6', model={'version':'V4.1.6','flows':[]})
        after['command'].insert(2, '-V')
        self.assertEqual('PASS', tool.comparison(before, after)['status'])

    def test_comparison_accepts_only_exact_reviewed_import_bytes(self):
        before = self.report(); after = copy.deepcopy(before)
        path = 'user/src/main/java/Converter.java'
        old = b'import javax.jms.Message;'; new = b'import jakarta.jms.Message;'
        before['userSourceHashes'] = {path: hashlib.sha256(old).hexdigest()}
        after.update(version='V4.1.6', model={'version':'V4.1.6','flows':[]}, userSourceHashes={path:hashlib.sha256(new).hexdigest()})
        plan = {'changes':[
            {'path':tool.MODEL.as_posix(), 'before':base64.b64encode(json.dumps(before['model']).encode()).decode(),
             'after':base64.b64encode(json.dumps(after['model']).encode()).decode()},
            {'path':path,'before':base64.b64encode(old).decode(),'after':base64.b64encode(new).decode()}]}
        self.assertEqual('PASS', tool.comparison(before, after, plan)['status'])
        self.assertEqual('FAIL', tool.comparison(before, after)['status'])
        nested_plan = copy.deepcopy(plan)
        nested_before = copy.deepcopy(before)
        nested_after = copy.deepcopy(after)
        nested_plan['changes'][0]['path'] = 'jar/' + tool.MODEL.as_posix()
        nested_plan['changes'][1]['path'] = 'jar/' + path
        nested_before['userSourceHashes'] = {'jar/' + path: before['userSourceHashes'][path]}
        nested_after['userSourceHashes'] = {'jar/' + path: after['userSourceHashes'][path]}
        self.assertEqual('PASS', tool.comparison(nested_before, nested_after, nested_plan)['status'])
        after['userSourceHashes'][path] = hashlib.sha256(new+b' // unrelated edit').hexdigest()
        self.assertEqual('FAIL', tool.comparison(before, after, plan)['status'])

if __name__=='__main__':unittest.main()
