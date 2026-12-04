(() => {
  const decodeBase64URL = (value) => {
    const normalized = value.replace(/-/g, "+").replace(/_/g, "/");
    const padded = normalized + "=".repeat((4 - (normalized.length % 4)) % 4);
    const binary = window.atob(padded);
    return Uint8Array.from(binary, (character) => character.charCodeAt(0));
  };

  const encodeBase64URL = (value) => {
    const bytes = new Uint8Array(value);
    let binary = "";
    for (const byte of bytes) {
      binary += String.fromCharCode(byte);
    }
    return window.btoa(binary).replace(/\+/g, "-").replace(/\//g, "_").replace(/=+$/g, "");
  };

  const parseRequestOptions = (options) => {
    if (window.PublicKeyCredential?.parseRequestOptionsFromJSON) {
      return {
        ...options,
        publicKey: window.PublicKeyCredential.parseRequestOptionsFromJSON(options.publicKey),
      };
    }
    const parsed = { ...options, publicKey: { ...options.publicKey } };
    parsed.publicKey.challenge = decodeBase64URL(parsed.publicKey.challenge);
    if (parsed.publicKey.allowCredentials) {
      parsed.publicKey.allowCredentials = parsed.publicKey.allowCredentials.map((credential) => ({
        ...credential,
        id: decodeBase64URL(credential.id),
      }));
    }
    return parsed;
  };

  const serializeAssertion = (credential) => {
    if (typeof credential.toJSON === "function") {
      return credential.toJSON();
    }
    return {
      id: credential.id,
      rawId: encodeBase64URL(credential.rawId),
      type: credential.type,
      authenticatorAttachment: credential.authenticatorAttachment || undefined,
      clientExtensionResults: credential.getClientExtensionResults(),
      response: {
        clientDataJSON: encodeBase64URL(credential.response.clientDataJSON),
        authenticatorData: encodeBase64URL(credential.response.authenticatorData),
        signature: encodeBase64URL(credential.response.signature),
        userHandle: credential.response.userHandle
          ? encodeBase64URL(credential.response.userHandle)
          : null,
      },
    };
  };

  const readError = async (response, fallback) => {
    try {
      const payload = await response.json();
      return payload.error || fallback;
    } catch (_) {
      return fallback;
    }
  };

  const bindAuthenticationForm = (form) => {
    if (form.dataset.passkeyAuthenticationBound === "true") return;
    form.dataset.passkeyAuthenticationBound = "true";
    const status = form.querySelector("[data-passkey-authentication-status]");
    const submit = form.querySelector("button[type='submit']");
    const passwordChange = form.hasAttribute("data-passkey-password-change");
    const dialog = passwordChange ? form.closest("dialog") : null;

    form.addEventListener("submit", async (event) => {
      event.preventDefault();
      if (submit.disabled) return;
      if (!window.PublicKeyCredential || !navigator.credentials?.get) {
        status.textContent = `${goferT("js.signin.passkey.unsupported")} ${form.dataset.fallback || ""}`.trim();
        return;
      }
      const newPassword = passwordChange ? form.elements.namedItem("new_password").value : null;
      const confirmPassword = passwordChange ? form.elements.namedItem("confirm_password").value : null;
      if (newPassword !== confirmPassword) {
        status.textContent = form.dataset.passwordMismatch;
        return;
      }
      const controller = dialog ? new AbortController() : null;
      const cancel = () => controller.abort();
      dialog?.addEventListener("close", cancel);
      submit.disabled = true;
      status.textContent = goferT("js.signin.passkey.waiting");
      try {
        const body = new URLSearchParams();
        if (form.dataset.identifierSource) {
          const identifier = document.querySelector(form.dataset.identifierSource);
          body.set("identifier", identifier?.value?.trim() || "");
        }
        const startHeaders = {
          "Content-Type": "application/x-www-form-urlencoded;charset=UTF-8",
        };
        if (form.dataset.startCsrf) {
          startHeaders["X-CSRF-Token"] = form.dataset.startCsrf;
        }
        const start = await fetch(form.dataset.startPath, {
          method: "POST",
          credentials: "same-origin",
          headers: startHeaders,
          body,
          signal: controller?.signal,
        });
        if (!start.ok) {
          throw new Error(await readError(start, goferT("js.signin.passkey.start_failed")));
        }
        const options = parseRequestOptions(await start.json());
        const credential = await navigator.credentials.get({ ...options, signal: controller?.signal });
        if (dialog && (!dialog.open || controller.signal.aborted || !form.isConnected)) {
          submit.disabled = false;
          status.textContent = "";
          return;
        }
        if (!credential) {
          throw new Error(goferT("js.signin.passkey.none_selected"));
        }
        status.textContent = goferT("js.signin.passkey.verifying");
        const finishHeaders = { "Content-Type": "application/json" };
        if (form.dataset.finishCsrf) {
          finishHeaders["X-CSRF-Token"] = form.dataset.finishCsrf;
        }
        const assertion = serializeAssertion(credential);
        const finish = await fetch(form.dataset.finishPath, {
          method: "POST",
          credentials: "same-origin",
          headers: finishHeaders,
          body: JSON.stringify(passwordChange ? {
            assertion,
            new_password: newPassword,
            confirm_password: confirmPassword,
          } : assertion),
        });
        if (!finish.ok) {
          throw new Error(await readError(finish, goferT("js.signin.passkey.verify_failed")));
        }
        const result = await finish.json();
        // A page with a change waiting for this verification sends it instead.
        if (!passwordChange && !form.dispatchEvent(new CustomEvent("gofer:verified", { bubbles: true, cancelable: true }))) return;
        window.location.assign(form.dataset.successRedirect || result.redirect || "/");
      } catch (error) {
        if (controller?.signal.aborted) {
          status.textContent = "";
        } else if (error?.name === "NotAllowedError") {
          status.textContent = `${goferT("js.signin.passkey.cancelled")} ${form.dataset.fallback || ""}`.trim();
        } else {
          status.textContent = error?.message || `${goferT("js.signin.passkey.verify_failed")} ${form.dataset.fallback || ""}`.trim();
        }
        submit.disabled = false;
      } finally {
        dialog?.removeEventListener("close", cancel);
      }
    });
  };

  const bind = (root = document) => {
    root.querySelectorAll("[data-passkey-authentication]").forEach(bindAuthenticationForm);
  };

  if (document.readyState === "loading") {
    document.addEventListener("DOMContentLoaded", () => bind());
  } else {
    bind();
  }
  document.addEventListener("htmx:afterSwap", (event) => bind(event.target));
})();
