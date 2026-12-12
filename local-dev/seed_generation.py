"""Запускает настоящий закреплённый генератор в отдельной копии plasma-android."""
import json
from pathlib import Path
import shutil
import subprocess
import tempfile

from compose_seed import require
from validate_compose_seed import ROOT, properties


def generate(run, manifest):
    generator = manifest['generator']
    require(generator['coreVersion'] == manifest['core']['version'], 'Версия Core генератора отличается')
    with tempfile.TemporaryDirectory(prefix='seed-generator-') as directory:
        checkout = Path(directory) / 'plasma-android'
        source = run.env.get('DSB_SEED_ANDROID_SOURCE', 'https://github.com/' + generator['repository'] + '.git')
        run.command('generator-clone', ['git', 'clone', '--no-checkout', source, checkout], timeout=600)
        commit = generator['commit']
        run.command('generator-fetch', ['git', '-C', checkout, 'fetch', 'origin', commit], timeout=600)
        run.command('generator-checkout', ['git', '-C', checkout, 'checkout', '--detach', commit])
        actual = subprocess.check_output(['git', '-C', str(checkout), 'rev-parse', 'HEAD'], text=True).strip()
        require(actual == commit, 'Не удалось закрепить исходники генератора')
        core = properties((checkout / 'sdds-core/uikit-compose/gradle.properties').read_text())
        version = '.'.join(core['version' + v] for v in ('Major', 'Minor', 'Patch'))
        release = manifest['core']['version']
        require(release in (version, f'{version}-dev.{actual}'), f'Core исходников генератора {version} отличается')
        # convention.core-dependencies подключает UIKit из sdds-core этой рабочей копии.
        module = checkout / generator['module']
        shutil.copytree(run.snapshot / '.sdds', module / '.sdds', dirs_exist_ok=True)
        config = module / '.sdds/config.json'
        data = json.loads(config.read_text())
        require(len(data['tenants']) == 1, 'Нужна одна тестовая тема')
        data['tenants'][0]['alias'] = 'SddsServ'
        config.write_text(json.dumps(data))
        build = module / 'build.gradle.kts'
        text = build.read_text()
        require('source(name = themeName, version = themeVersion, alias = themeAlias)' in text,
                'Изменился контракт подключения темы генератора')
        require('source(name = componentsName, version = componentsVersion, alias = themeAlias)' in text,
                'Изменился контракт подключения компонентов генератора')
        text = text.replace('source(name = themeName, version = themeVersion, alias = themeAlias)',
                            '// Данные экспортированы из изолированной тестовой ДС в .sdds.')
        text = text.replace('source(name = componentsName, version = componentsVersion, alias = themeAlias)',
                            '// Конфигурации из .sdds/components, без удалённого исходного архива.')
        build.write_text(text)
        catalog = (checkout / 'gradle/libs.versions.toml').read_text()
        require(f'sdds-uikit-compose = "{version}"' in catalog, 'Библиотека Core в каталоге не совпадает')
        prefix = ':' + Path(generator['module']).name
        # Kotlin runs inside Gradle here. Override the CI user-home JVM-only
        # 1 GiB limit for this external build, without changing other contours.
        gradle = ['./gradlew', '--no-daemon', '--max-workers=1',
                  '-Dorg.gradle.jvmargs=-Xmx4g -Dfile.encoding=UTF-8',
                  '-Pkotlin.compiler.execution.strategy=in-process', '-p', 'tokens']
        command = gradle + [prefix + ':generateComposeTheme', prefix + ':generateComposeComponents', '--stacktrace']
        compile_command = gradle + [prefix + ':compileKotlinJvm', '--stacktrace']
        env = dict(run.env)
        default_sdk = Path.home() / 'Library/Android/sdk'
        if not env.get('ANDROID_HOME') and default_sdk.is_dir():
            env['ANDROID_HOME'] = str(default_sdk)
        run.command('generator-build', command, checkout, env=env, timeout=1800)
        # autoGenerate=false: сначала явная генерация, затем отдельная компиляция.
        # Иначе pinned plugin не объявляет dependency Compose resource-copy на ручную генерацию.
        run.command('generator-compile', compile_command, checkout, env=env, timeout=1800)
        sources = list(module.rglob('*.kt'))
        require(sources, 'Генератор не создал Kotlin')
        return dict(commit=commit, coreVersion=release, commands=[command, compile_command], kotlinFiles=len(sources))
