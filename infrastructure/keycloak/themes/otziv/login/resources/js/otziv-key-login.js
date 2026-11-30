import {
    familiarDevice, forgetRefusedKey, forgetRememberedUsername, noteAssertion, rememberedCredential, rememberDevice,
    takeAssertion,
} from "./otziv-key-memory.js";

const assertion = document.getElementById("webauth");
const button = document.getElementById("authenticateWebAuthnButton");
const choice = document.getElementById("passkey-choice");
const status = document.getElementById("passkey-login-status");
const loginForm = document.getElementById("kc-form-login");
const { username, password } = loginForm.elements;
const remember = document.getElementById("rememberMe");
const data = assertion.dataset;
let codec;
let pending;
let fieldIntent;
let submitted = false;
let offered = false;

function stopRequest() {
    const previous = pending;
    pending = undefined;
    previous?.controller.abort();
    button.disabled = !codec || submitted;
}

function usePassword(event) {
    if (choice.contains(event.target)) return;
    fieldIntent = event.target;
    // Conditional UI belongs to username autofill. Keep it while the user types there.
    if (pending?.mode !== "conditional" || event.target !== username) stopRequest();
}

function offerRecorded() {
    return offered || history.state?.otzivPasskeyOffered === true;
}

function recordOffer() {
    offered = true;
    try {
        history.replaceState({ ...history.state, otzivPasskeyOffered: true }, "");
    } catch {
        // The in-memory flag still prevents a second automatic prompt on this page.
    }
}

function serverCredentialIds() {
    return Array.from(document.querySelectorAll('#authn_select input[name="authn_use_chk"]'), input => input.value);
}

function rememberedUsername() {
    // Keycloak marks a remembered cookie prefill separately from an OIDC login_hint.
    const name = data.rememberedUsername;
    return remember?.checked && data.hasError !== "true" && name && name === username?.value ? name : "";
}

function matchesAccount(record) {
    if (data.identified === "true") return serverCredentialIds().includes(record.id);
    const loginHint = username?.value.trim();
    if (loginHint) {
        if (record.username) return loginHint === record.username;
        return !record.shared && Boolean(record.lastRememberedUsername) &&
            record.lastRememberedUsername === rememberedUsername();
    }
    return !record.shared;
}

function requestOptions(target) {
    const decode = value => codec.parse(value, { loose: true });
    const publicKey = { rpId: data.rp, challenge: decode(data.challenge), allowCredentials: [] };
    if (target) {
        publicKey.allowCredentials = [{ type: "public-key", id: decode(target.id), transports: ["internal"] }];
    } else if (data.identified === "true") {
        publicKey.allowCredentials = serverCredentialIds().map(id => ({ type: "public-key", id: decode(id) }));
    }
    if (data.verification !== "not specified") publicKey.userVerification = data.verification;
    if (Number(data.timeout) > 0) publicKey.timeout = Number(data.timeout) * 1000;
    return publicKey;
}

function submitAssertion(credential, target) {
    const encode = value => codec.stringify(new Uint8Array(value), { pad: false });
    const response = credential.response;
    const fields = assertion.elements;
    fields.clientDataJSON.value = encode(response.clientDataJSON);
    fields.authenticatorData.value = encode(response.authenticatorData);
    fields.signature.value = encode(response.signature);
    fields.credentialId.value = credential.id;
    // For an allow-listed key the authenticator may omit the handle. Keycloak
    // still needs the owner to look up and verify this exact credential.
    fields.userHandle.value = response.userHandle ? encode(response.userHandle) :
        (target?.id === credential.id ? target.userHandle : "");
    fields.rememberMe.disabled = !remember;
    fields.rememberMe.value = remember?.checked ? "on" : "off";
    // A cookie prefill describes the previous visit, not the owner of this assertion.
    rememberDevice(data.realm, credential.authenticatorAttachment, credential.id, fields.userHandle.value,
        { lastRememberedUsername: rememberedUsername() });
    // If the server refuses this key, the page that answers stops offering it.
    noteAssertion(data.realm, credential.id);
    submitted = true;
    button.disabled = true;
    assertion.requestSubmit();
}

async function signIn(mode, target) {
    if (!codec || submitted || (pending && pending.mode !== "conditional")) return;
    stopRequest();
    const controller = new AbortController();
    pending = { mode, controller };
    status.textContent = "";
    if (mode !== "conditional") {
        recordOffer();
        button.disabled = true;
    }
    try {
        const credential = await navigator.credentials.get({
            publicKey: requestOptions(target),
            mediation: mode === "conditional" ? "conditional" : "required",
            signal: controller.signal,
        });
        if (pending?.controller === controller && credential) submitAssertion(credential, target);
    } catch (error) {
        if (pending?.controller !== controller || mode === "conditional") return;
        const cancelled = error?.name === "NotAllowedError" || error?.name === "AbortError";
        status.textContent = cancelled ? data.cancelled : data.error;
        if (cancelled) (username?.value ? password : username || password)?.focus({ preventScroll: true });
    } finally {
        if (pending?.controller === controller) {
            pending = undefined;
            button.disabled = submitted;
        }
    }
}

function canOffer(conditional = false) {
    return !submitted && (!fieldIntent || (conditional && fieldIntent === username)) && !offerRecorded() && !document.hidden &&
        data.hasError !== "true" && !(password.value && document.activeElement === password) &&
        performance.getEntriesByType("navigation")[0]?.type !== "back_forward";
}

async function initialChoice() {
    if (familiarDevice(data.realm)) {
        if (!canOffer()) return;
        const record = rememberedCredential(data.realm);
        if (record && matchesAccount(record)) {
            await signIn("auto", record);
        } else if (!record || (data.identified !== "true" && !record.username && !record.shared)) {
            // Legacy hints may have no proven name for the account in the login field.
            await signIn("auto");
        }
    } else if (data.mediation === "conditional" && data.identified !== "true" && canOffer(true)) {
        const platformAvailable = data.attachment !== "platform" ||
            await PublicKeyCredential.isUserVerifyingPlatformAuthenticatorAvailable?.();
        if (platformAvailable && await PublicKeyCredential.isConditionalMediationAvailable?.() && canOffer(true)) {
            await signIn("conditional");
        }
    }
}

button.addEventListener("click", () => signIn("manual"));
loginForm.addEventListener("pointerdown", usePassword);
loginForm.addEventListener("keydown", usePassword);
loginForm.addEventListener("input", usePassword);
loginForm.addEventListener("submit", () => {
    forgetRememberedUsername(data.realm);
    fieldIntent = loginForm;
    submitted = true;
    stopRequest();
});
window.addEventListener("pagehide", () => {
    fieldIntent = loginForm;
    stopRequest();
});
window.addEventListener("pageshow", event => {
    if (event.persisted) {
        fieldIntent = loginForm;
        submitted = false;
        stopRequest();
        // Form button state can be restored by the browser along with this page.
        document.getElementById("kc-login").disabled = false;
    }
});

// Read on every load: the note belongs to the assertion this page answers, never to a later one.
const refusedKey = takeAssertion(data.realm);
if (data.hasError === "true") {
    forgetRememberedUsername(data.realm);
    // An error right after an assertion means the server refused that key. Keeping it would
    // open the fingerprint sheet on every visit for a key that can never sign in.
    if (refusedKey) forgetRefusedKey(data.realm, refusedKey);
}
if (window.isSecureContext && window.PublicKeyCredential && navigator.credentials?.get) {
    try {
        ({ base64url: codec } = await import(data.codecUrl));
        choice.hidden = false;
        button.disabled = false;
        if (document.hidden) {
            document.addEventListener("visibilitychange", () => initialChoice().catch(() => {}), { once: true });
        } else {
            initialChoice().catch(() => {});
        }
    } catch {
        // A failed capability probe must leave manual sign-in available.
        if (!codec) choice.hidden = true;
    }
} else {
    choice.hidden = true;
}
