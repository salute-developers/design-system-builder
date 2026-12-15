"""Готовит отдельный каталог для upload: очищает JSON, trace ZIP и ZIP внутри HTML."""
import base64
import binascii
import io
import json
from pathlib import Path
import re
import shutil
import sys
import tempfile
import zipfile

PRIVATE_KEYS = {
    'authorization', 'cookie', 'setcookie', 'password', 'accesstoken', 'refreshtoken',
    'idtoken', 'clientsecret', 'authaccesstoken', 'authrefreshtoken',
    'authdsbprodaccesstoken', 'authdsbprodrefreshtoken',
}
LIMIT = 256 * 1024 * 1024


def private(name):
    return re.sub(r'[^a-z0-9]', '', str(name).lower()) in PRIVATE_KEYS


def redact(text):
    text = re.sub(r'\beyJ[A-Za-z0-9_-]+\.[A-Za-z0-9_-]+\.[A-Za-z0-9_-]+\b', '[redacted-jwt]', text)
    text = re.sub(r'(Bearer\s+)[^\s"\'<>]+', r'\1[redacted]', text, flags=re.I)
    return re.sub(r'((?:access_token|refresh_token|client_secret|password)["\']?\s*[:=]\s*["\']?)[^\s"\'&,}]+',
                  r'\1[redacted]', text, flags=re.I)


def clean_json(value, archive_depth=0, cookie=False):
    if isinstance(value, dict):
        secret_value = private(value.get('name', '')) or cookie
        result = {}
        for key, item in value.items():
            if private(key) or (key == 'value' and secret_value):
                result[key] = '[redacted]'
            elif key in ('body', 'base64') and isinstance(item, str):
                try:
                    decoded = base64.b64decode(item, validate=True)
                except (binascii.Error, ValueError):
                    result[key] = redact(item)
                else:
                    cleaned = clean_bytes(decoded, archive_depth + 1)
                    result[key] = base64.b64encode(cleaned).decode() if cleaned != decoded else item
            else:
                result[key] = clean_json(item, archive_depth, cookie=key == 'cookies')
        return result
    if isinstance(value, list):
        return [clean_json(item, archive_depth, cookie=cookie) for item in value]
    return redact(value) if isinstance(value, str) else value


def clean_zip(data, depth):
    if depth > 8:
        raise ValueError('Слишком много вложенных архивов')
    output = io.BytesIO()
    with zipfile.ZipFile(io.BytesIO(data)) as archive, zipfile.ZipFile(output, 'w') as destination:
        if sum(item.file_size for item in archive.infolist()) > LIMIT:
            raise ValueError('Слишком большой распакованный архив')
        for item in archive.infolist():
            # Ссылки trace остаются работоспособны: имена ресурсов сохраняются.
            destination.writestr(item, clean_bytes(archive.read(item), depth + 1))
    return output.getvalue()


def clean_bytes(data, depth=0, viewer=False):
    if depth > 8:
        raise ValueError('Слишком глубокие вложенные данные')
    if data.startswith(b'PK\x03\x04'):
        return clean_zip(data, depth)
    try:
        text = data.decode('utf-8')
    except UnicodeError:
        return data  # PNG/шрифты не являются текстовыми сессиями.
    try:
        parsed = json.loads(text)
    except (ValueError, TypeError):
        pass
    else:
        return (json.dumps(clean_json(parsed, depth), ensure_ascii=False) + '\n').encode()
    lines = text.splitlines()
    if lines and all(line.startswith('{') for line in lines if line):
        try:
            parsed_lines = [json.loads(line) for line in lines if line]
        except (ValueError, TypeError):
            pass
        else:
            return ('\n'.join(json.dumps(clean_json(item, depth), ensure_ascii=False)
                              for item in parsed_lines) + '\n').encode()
    # HTML reporter хранит JSON отчёта в data:application/zip;base64.
    def embedded(match):
        decoded = base64.b64decode(match.group(1), validate=True)
        return 'data:application/zip;base64,' + base64.b64encode(clean_zip(decoded, depth + 1)).decode()
    text = re.sub(r'data:application/zip;base64,([A-Za-z0-9+/=]+)', embedded, text)
    return (text if viewer else redact(text)).encode()


def sanitize(source, destination):
    source, destination = source.resolve(), destination.resolve()
    if source == destination or source in destination.parents or destination in source.parents:
        raise ValueError('Нужны независимые каталоги исходных и очищенных артефактов')
    # Upload читает только destination. При отмене/ошибке там не бывает частично очищенных данных.
    if destination.exists():
        shutil.rmtree(destination)
    if not source.is_dir():
        return
    destination.parent.mkdir(parents=True, exist_ok=True)
    temporary = Path(tempfile.mkdtemp(prefix='e2e-sanitizing-', dir=destination.parent))
    try:
        for path in source.rglob('*'):
            if path.is_symlink():
                raise ValueError('Ссылки в артефактах запрещены')
            if path.is_file():
                original = path.read_bytes()
                if len(original) > LIMIT:
                    raise ValueError('Слишком большой файл диагностики')
                target = temporary / path.relative_to(source)
                target.parent.mkdir(parents=True, exist_ok=True)
                relative = path.relative_to(source)
                # Reporter code is static; test data lives in the embedded ZIP and html/data.
                viewer = (relative.as_posix() == 'html/index.html' or
                          (relative.parts[:2] == ('html', 'trace') and
                           relative.suffix in ('.html', '.js', '.css')))
                target.write_bytes(clean_bytes(original, viewer=viewer))
        temporary.rename(destination)  # Публикация целого проверенного каталога одним действием.
    finally:
        if temporary.exists():
            shutil.rmtree(temporary)


if __name__ == '__main__':
    try:
        sanitize(Path(sys.argv[1]), Path(sys.argv[2]))
    except Exception as error:
        print(f'Не удалось очистить артефакты: {type(error).__name__}', file=sys.stderr)
        sys.exit(1)
