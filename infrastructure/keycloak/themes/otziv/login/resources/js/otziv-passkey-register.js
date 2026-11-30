import { checkAuthSession, startSessionPolling } from "./authChecker.js";

const form = document.getElementById("register");
const label = document.getElementById("userLabel");
const register = document.getElementById("registerWebAuthn");
const retry = document.getElementById("retryWebAuthn");
const cancel = document.getElementById("cancelWebAuthnAIA");
const status = document.getElementById("passkey-status");
const error = document.getElementById("passkey-error");
const fields = ["clientDataJSON", "attestationObject", "publicKeyCredentialId", "transports", "authenticatorAttachment"];
let codec;
let active;
let retryTimer;
let posting = false;

function creationOptions(data) {
    const decode = value => codec.parse(value, { loose: true });
    const specified = value => value && value !== "not specified";
    const selection = {};
    if (specified(data.attachment)) selection.authenticatorAttachment = data.attachment;
    if (specified(data.verification)) selection.userVerification = data.verification;
    if (specified(data.residentKey)) {
        selection.residentKey = data.residentKey;
        selection.requireResidentKey = data.residentKey === "required";
    } else if (specified(data.requireResidentKey)) {
        selection.requireResidentKey = data.requireResidentKey === "Yes";
        selection.residentKey = selection.requireResidentKey ? "required" : "discouraged";
    }
    const algorithms = data.algorithms ? data.algorithms.split(",").map(Number) : [-7];
    const publicKey = {
        challenge: decode(data.challenge),
        rp: { id: data.rpId, name: data.rpName },
        user: { id: decode(data.userId), name: data.username, displayName: data.username },
        pubKeyCredParams: algorithms.map(alg => ({ type: "public-key", alg })),
    };
    if (Object.keys(selection).length) publicKey.authenticatorSelection = selection;
    if (specified(data.attestation)) publicKey.attestation = data.attestation;
    if (Number(data.timeout) > 0) publicKey.timeout = Number(data.timeout) * 1000;
    if (data.excludeIds) publicKey.excludeCredentials = data.excludeIds.split(",").map(id => ({ type: "public-key", id: decode(id) }));
    return publicKey;
}

function showError(message) {
    error.textContent = message;
    error.hidden = !message;
}

function reset() {
    const previous = active;
    active = undefined;
    previous?.abort();
    clearTimeout(retryTimer);
    posting = false;
    register.disabled = !codec;
    if (cancel) cancel.disabled = false;
    retry.hidden = true;
    status.textContent = "";
    for (const name of fields) form.elements.namedItem(name).value = "";
}

function showRetry() {
    if (active && !posting) retry.hidden = false;
}

async function createPasskey() {
    if (!codec || active || posting) return;
    showError("");
    const controller = new AbortController();
    active = controller;
    register.disabled = true;
    status.textContent = status.dataset.waiting;
    retryTimer = setTimeout(showRetry, 12000);
    try {
        const credential = await navigator.credentials.create({
            publicKey: creationOptions(form.dataset),
            signal: controller.signal,
        });
        if (active !== controller) return;
        const encode = value => codec.stringify(new Uint8Array(value), { pad: false });
        const response = credential.response;
        form.elements.clientDataJSON.value = encode(response.clientDataJSON);
        form.elements.attestationObject.value = encode(response.attestationObject);
        form.elements.publicKeyCredentialId.value = encode(credential.rawId);
        const transports = response.getTransports?.();
        form.elements.transports.value = Array.isArray(transports) ? transports.join(",") : "";
        form.elements.authenticatorAttachment.value = credential.authenticatorAttachment || "";
        label.value = label.value.trim() || label.defaultValue;
        clearTimeout(retryTimer);
        retry.hidden = true;
        posting = true;
        if (cancel) cancel.disabled = true;
        status.textContent = status.dataset.saving;
        form.requestSubmit();
    } catch (failure) {
        if (active !== controller) return;
        reset();
        const messages = error.dataset;
        const reason = {
            NotAllowedError: messages.cancelled,
            AbortError: messages.cancelled,
            InvalidStateError: messages.exists,
            NotSupportedError: messages.unsupported,
        }[failure?.name];
        showError(reason || messages.failed);
        register.focus({ preventScroll: true });
    }
}

form.addEventListener("submit", event => {
    if (!posting) {
        event.preventDefault();
        createPasskey();
    }
});
retry.addEventListener("click", () => {
    reset();
    createPasskey();
});
cancel?.form.addEventListener("submit", reset);
document.addEventListener("visibilitychange", () => {
    // Returning from a native sheet can precede its successful response.
    if (!document.hidden) showRetry();
});
window.addEventListener("pagehide", reset);
window.addEventListener("pageshow", event => {
    if (event.persisted) reset();
});

const platform = navigator.userAgent.match(/iPhone|iPad|Android|Windows|Macintosh/i)?.[0];
if (platform && label.value === label.defaultValue) {
    label.defaultValue = platform === "Macintosh" ? (navigator.maxTouchPoints > 1 ? "iPad" : "Mac") : platform;
    label.value = label.defaultValue;
}
startSessionPolling(form.dataset.sessionUrl);
if (form.dataset.sessionHash) checkAuthSession(form.dataset.sessionHash);
if (window.isSecureContext && window.PublicKeyCredential && navigator.credentials?.create) {
    try {
        ({ base64url: codec } = await import(form.dataset.codecUrl));
        register.disabled = false;
    } catch {
        showError(error.dataset.failed);
    }
} else {
    showError(error.dataset.unsupported);
}
