const assert = require('node:assert/strict')
const fs = require('node:fs')
const path = require('node:path')
const vm = require('node:vm')

const source = fs.readFileSync(path.join(__dirname, '../assets/js/passkey-authentication.js'), 'utf8')
const newPassword = 'a unique replacement password'
const assertion = { id: 'test-credential' }

function setup({ confirmPassword = newPassword, passwordChange = true, cancelled = false } = {}) {
  const calls = []
  const redirects = []
  const submit = { disabled: false }
  const status = { textContent: '' }
  const dialog = new EventTarget()
  dialog.open = true
  const listeners = {}
  const form = {
    dataset: {
      startPath: '/start',
      startCsrf: 'start-proof',
      finishPath: '/finish',
      finishCsrf: 'finish-proof',
      passwordMismatch: 'The new password fields do not match.',
    },
    elements: {
      namedItem(name) {
        return { value: name === 'new_password' ? newPassword : confirmPassword }
      },
    },
    isConnected: true,
    hasAttribute(name) { return name === 'data-passkey-password-change' && passwordChange },
    closest() { return dialog },
    querySelector(selector) {
      return selector === "button[type='submit']" ? submit : status
    },
    addEventListener(name, callback) { listeners[name] = callback },
    dispatchEvent() { return true },
  }
  vm.runInNewContext(source, {
    AbortController,
    URLSearchParams,
    CustomEvent: class {},
    document: {
      readyState: 'complete',
      querySelectorAll() { return [form] },
      addEventListener() {},
    },
    window: {
      PublicKeyCredential: { parseRequestOptionsFromJSON(options) { return options } },
      location: { assign(url) { redirects.push(url) } },
    },
    navigator: {
      credentials: {
        async get() {
          if (cancelled) {
            dialog.open = false
            dialog.dispatchEvent(new Event('close'))
          }
          return { toJSON() { return assertion } }
        },
      },
    },
    async fetch(url, options) {
      calls.push({ url, options })
      const payload = url === '/start' ? { publicKey: {} } : { redirect: '/settings/security?password_changed=1' }
      return { ok: true, async json() { return payload } }
    },
    goferT(key) { return key },
  })
  const send = () => listeners.submit({ preventDefault() {} })
  return { calls, redirects, submit, status, send }
}

async function run() {
  const change = setup()
  await change.send()
  assert.deepEqual(change.calls.map(({ url }) => url), ['/start', '/finish'])
  assert.equal(change.calls[0].options.body.toString(), '')
  assert.equal(change.calls[0].options.headers['X-CSRF-Token'], 'start-proof')
  assert.equal(change.calls[1].options.headers['X-CSRF-Token'], 'finish-proof')
  assert.deepEqual(JSON.parse(change.calls[1].options.body), {
    assertion,
    new_password: newPassword,
    confirm_password: newPassword,
  })
  assert.deepEqual(change.redirects, ['/settings/security?password_changed=1'])

  const mismatch = setup({ confirmPassword: 'a different replacement password' })
  await mismatch.send()
  assert.equal(mismatch.calls.length, 0)
  assert.equal(mismatch.status.textContent, 'The new password fields do not match.')

  const cancelled = setup({ cancelled: true })
  await cancelled.send()
  assert.deepEqual(cancelled.calls.map(({ url }) => url), ['/start'])
  assert.deepEqual(cancelled.redirects, [])
  assert.equal(cancelled.submit.disabled, false)

  const existing = setup({ passwordChange: false })
  await existing.send()
  assert.deepEqual(JSON.parse(existing.calls[1].options.body), assertion)

  console.log('Passkey password changes verify before sending the new password and honor a cancelled dialog.')
}

run().catch((error) => {
  console.error(error)
  process.exitCode = 1
})
