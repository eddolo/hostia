"""Optional HOSTIA_TV_PAIRING=1 scenario for tv_emulator.py's disposable hub.

Enter just after the first fingerprint match on a blank emulator. All traffic
uses the caller's existing fixture helpers. No user-supplied login is needed.
"""
import re
import secrets
import subprocess


def check_pairing(owner, api, adb, ui, expect, tap, key):
    def nodes(tree):
        return [n for n in tree.iter('node') if n.get('package') == 'local.hostia.tv']

    def pending():
        return api('tv/requests', token=owner)['rows']

    def devices():
        return api('devices', token=owner)

    def request():
        tap('Request access')
        tree, _ = expect('Approve on the owner dashboard')
        visible = nodes(tree)
        assert any(n.get('content-desc') == 'Scan to approve this TV' for n in visible)
        digits, = [n.get('text') for n in visible if re.fullmatch(r'[0-9]{3} [0-9]{3}', n.get('text', ''))]
        row, = pending()
        assert row['digits'] == digits.replace(' ', ''), 'TV and dashboard digits differ'
        return dict(id=row['id'], digits=row['digits'])

    assert not devices() and not pending(), 'Pairing requires an unused fixture'
    denied = request()
    api('tv/requests', dict(denied, action='deny'), owner)
    tree, _ = expect('Request denied, expired or cancelled. Check with the owner.')
    assert any(n.get('text') == 'Request access' for n in nodes(tree))
    assert not pending() and not devices(), 'Denied request granted access'

    fresh = request()
    # Six displayed digits may repeat by chance. The unique request must change.
    assert fresh['id'] != denied['id'], 'TV reused the denied request'
    api('tv/requests', dict(fresh, action='approve', user='reader', hour=False), owner)
    expect('Alpine')
    approved, = devices()
    assert approved['user'] == 'reader' and approved['paired'] and approved['trusted']
    assert approved['sessions'] == 1 and not pending()
    print('TV denial, fresh matching owner request and approval passed', flush=True)

    # Use a new viewer and an empty profile so a saved cookie or QR grant
    # cannot make a broken manual pairing flow look successful.
    password = secrets.token_hex(12)
    api('accounts', dict(user='manual', password=password, enabled=True, role='viewer'), owner)
    tap('More')
    tap('Switch profile')
    tap('Add profile')
    tap('Connect')
    tree, _ = expect('Fingerprints match')
    fingerprint = api('library', token=owner)['network']['fingerprint']
    lines = [n.get('text') for n in nodes(tree)]
    assert len(fingerprint) == 95 and all(fingerprint[i:i+23] in lines for i in range(0, 96, 24))
    tap('Fingerprints match')
    ticket = api('devices', dict(user='manual', label='Manual test TV'), owner)
    assert re.fullmatch(r'[0-9a-f]{20}', ticket['code']), 'Unexpected fixture code format'

    # D-pad Down follows the app's field order even on TV keyboards that
    # hide hints on password inputs. Check focus before sending each value.
    tap('Username')
    if 'mInputShown=true' in adb('shell', 'dumpsys', 'input_method'):
        key(4)
    for index, value in enumerate(('manual', password, ticket['code'])):
        fields = [n for n in nodes(ui()) if n.get('class') == 'android.widget.EditText']
        assert len(fields) == 4 and fields[index].get('focused') == 'true', \
            f'Unexpected TV sign-in focus at field {index + 1}'
        assert index == 0 or fields[index].get('password') == 'true', 'Unmasked sign-in field'
        try:
            adb('shell', 'input', 'text', value)
        except subprocess.SubprocessError:
            raise AssertionError('Could not enter synthetic TV sign-in data') from None
        key(20)
    key(20)  # Skip the optional authenticator field.
    assert expect('Sign in')[1].get('focused') == 'true'
    key(23)
    tree, _ = expect('No videos yet. Ask the owner to share videos with this account.')
    assert not any(n.get('text') in ('Alpine', 'Harbour') for n in nodes(tree))
    manual, = [d for d in devices() if d['user'] == 'manual']
    assert manual['id'] == ticket['id'] and manual['paired'] and manual['sessions'] == 1
    assert not pending(), 'Manual pairing unexpectedly requested owner approval'
    print('Manual TV pairing and unshared viewer isolation passed', flush=True)
