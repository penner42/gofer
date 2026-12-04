const assert = require("node:assert/strict")
const fs = require("node:fs")
const path = require("node:path")
const vm = require("node:vm")

const resources = path.resolve(process.argv[2] || path.join(__dirname, "../android/app/src/main/res"))
const theme = fs.readFileSync(path.join(resources, "values/styles.xml"), "utf8")
assert.match(theme, /<item name="android:windowActionBar">false<\/item>/)
assert.match(theme, /<item name="android:windowNoTitle">true<\/item>/)
const script = fs.readFileSync(path.join(resources, "raw/device_settings.js"), "utf8")

const messages = []
let about
let entry
let onMutation
let click
const window = { GoferAndroidSettings: { postMessage: (message) => messages.push(message) } }
window.top = window
const document = {
  documentElement: {},
  querySelector: () => about,
  createElement(tag) {
    if (tag === "span") {
      return { setAttribute() {} }
    }
    entry = {
      tag,
      setAttribute() {},
      classList: { add() {} },
      addEventListener(type, listener) {
        assert.equal(type, "click")
        click = listener
      },
      append(icon, text) { this.label = text.textContent }
    }
    return entry
  },
}

const context = vm.createContext({
  window, document,
  MutationObserver: class {
    constructor(listener) { onMutation = listener }
    observe() {}
  }
})

function renderSidebar(className) {
  const rows = [{ className }]
  about = {
    parentElement: { querySelector: () => rows[0] },
    before(link) {
      rows.splice(rows.indexOf(this), 0, link)
      link.nextElementSibling = this
    }
  }
  rows.push(about)
  return rows
}

const install = vm.runInContext(`(${script})`, context)
delete window.GoferAndroidSettings
install("This device")
assert.equal(entry, undefined)

window.GoferAndroidSettings = { postMessage: (message) => messages.push(message) }
install("This device")
const rows = renderSidebar("initial-settings-style")
onMutation()
onMutation()
install("This device")
assert.deepEqual(rows, [rows[0], entry, about])
assert.equal(entry.tag, "a")
assert.equal(entry.label, "This device")
assert.equal(entry.className, "initial-settings-style")

let prevented = false
const preventDefault = () => { prevented = true }
click({ isTrusted: false, preventDefault })
assert.equal(prevented, true)
assert.deepEqual(messages, [])
prevented = false
click({ isTrusted: true, preventDefault })
assert.equal(prevented, true)
assert.deepEqual(messages, ["open"])

const replacement = renderSidebar("replacement-settings-style")
onMutation()
assert.deepEqual(replacement, [replacement[0], entry, about])
assert.equal(entry.className, "replacement-settings-style")
console.log("Android device settings regression checks passed")
