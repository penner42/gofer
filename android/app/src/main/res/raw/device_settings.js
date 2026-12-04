function installDeviceSettings(label) {
  const bridge = window.GoferAndroidSettings
  if (!bridge || window.top !== window || window.goferDeviceSettingsInstalled) return
  window.goferDeviceSettingsInstalled = true

  // The Settings drawer applies its mobile typography to navigation links.
  const entry = document.createElement("a")
  entry.href = "#this-device"
  entry.setAttribute("aria-haspopup", "dialog")
  entry.addEventListener("click", (event) => {
    event.preventDefault()
    if (event.isTrusted) bridge.postMessage("open")
  })

  const icon = document.createElement("span")
  icon.className = "size-5 shrink-0"
  icon.setAttribute("aria-hidden", "true")
  // The settings sidebar uses Lucide icons with the same stroke and dimensions.
  icon.innerHTML = '<svg class="size-4" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><rect width="14" height="20" x="5" y="2" rx="2"></rect><path d="M12 18h.01"></path></svg>'
  const text = document.createElement("span")
  text.className = "flex-1 truncate"
  text.textContent = label
  entry.append(icon, text)

  function addSettingsEntry() {
    const about = document.querySelector('[data-settings-sidebar-link][data-settings-sidebar-value="about"]')
    if (!about || entry.nextElementSibling === about) return
    const inactiveRow = about.parentElement.querySelector("[data-settings-sidebar-link]:not([aria-current])")
    if (!inactiveRow) return
    entry.className = inactiveRow.className
    about.before(entry)
  }

  addSettingsEntry()
  // Gofer can replace the entire sidebar when navigating without a page load.
  new MutationObserver(addSettingsEntry).observe(document.documentElement, { childList: true, subtree: true })
}
