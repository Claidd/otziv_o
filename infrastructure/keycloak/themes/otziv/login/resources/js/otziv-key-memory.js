// These are public lookup hints. Keycloak verifies the signature and the key's owner.
const devicePrefix = "otziv.passkey.device.v1.";
const credentialPrefix = "otziv.passkey.credential.v1.";

function validBase64url(value, maxLength) {
    return typeof value === "string" && value.length <= maxLength && value.length % 4 !== 1 &&
        /^[A-Za-z0-9_-]+$/.test(value);
}

export function rememberedCredential(realm) {
    try {
        const record = JSON.parse(localStorage.getItem(credentialPrefix + realm));
        if (validBase64url(record?.id, 1364) && validBase64url(record.userHandle, 86) &&
            typeof record.username === "string" && typeof record.shared === "boolean") return record;
    } catch {
        // Old profiles, private browsing and corrupt hints can use the account chooser.
    }
}

export function familiarDevice(realm) {
    try {
        return localStorage.getItem(devicePrefix + realm) === "1";
    } catch {
        return false;
    }
}

export function rememberDevice(realm, attachment, id, userHandle, { registeredUsername, lastRememberedUsername } = {}) {
    if (attachment === "cross-platform") return;
    try {
        localStorage.setItem(devicePrefix + realm, "1");
        if (attachment !== "platform" || !validBase64url(id, 1364) || !validBase64url(userHandle, 86)) return;
        const previous = rememberedCredential(realm);
        const sameAccount = previous?.userHandle === userHandle;
        const shared = Boolean(previous && (!sameAccount || previous.shared));
        localStorage.setItem(credentialPrefix + realm, JSON.stringify({
            id, userHandle, shared,
            username: registeredUsername?.trim() || (sameAccount && previous.username) || "",
            lastRememberedUsername: shared ? "" : lastRememberedUsername || "",
        }));
    } catch {
        // Sign-in and registration also work with storage disabled.
    }
}

export function forgetRememberedUsername(realm) {
    try {
        const record = rememberedCredential(realm);
        if (record?.lastRememberedUsername) {
            record.lastRememberedUsername = "";
            localStorage.setItem(credentialPrefix + realm, JSON.stringify(record));
        }
    } catch {
        // The password form remains available when the browser blocks storage.
    }
}

// One tab, one attempt: the key whose assertion is on its way to the server. The page that
// answers reads it once, so a note of an earlier sign-in never outlives the next login page.
const attemptPrefix = "otziv.passkey.attempt.v1.";
const attemptSeconds = 120;

export function noteAssertion(realm, id) {
    try {
        if (validBase64url(id, 1364)) sessionStorage.setItem(attemptPrefix + realm, id + "." + Date.now());
    } catch {
        // Without tab storage a refused key is simply offered again, as before.
    }
}

export function takeAssertion(realm) {
    try {
        const note = sessionStorage.getItem(attemptPrefix + realm);
        sessionStorage.removeItem(attemptPrefix + realm);
        const split = note ? note.lastIndexOf(".") : -1;
        if (split < 1) return "";
        const age = Date.now() - Number(note.slice(split + 1));
        const id = note.slice(0, split);
        return validBase64url(id, 1364) && age >= 0 && age <= attemptSeconds * 1000 ? id : "";
    } catch {
        return "";
    }
}

// The server refused this key: it was removed in the cabinet, belongs to a disabled account or
// was never saved. Stop offering it. A sign-in or registration with a good key remembers the
// device again; another key that this device still remembers is left alone.
export function forgetRefusedKey(realm, id) {
    try {
        const record = rememberedCredential(realm);
        if (record && record.id !== id) return;
        localStorage.removeItem(credentialPrefix + realm);
        localStorage.removeItem(devicePrefix + realm);
    } catch {
        // The password form remains available when the browser blocks storage.
    }
}

const registration = document.querySelector("form#register[data-realm]");
registration?.addEventListener("submit", () => {
    const fields = registration.elements;
    if (fields.publicKeyCredentialId.value && fields.attestationObject.value && fields.clientDataJSON.value) {
        const { realm, username, userId } = registration.dataset;
        rememberDevice(realm, fields.authenticatorAttachment.value,
            fields.publicKeyCredentialId.value, userId, { registeredUsername: username });
    }
});
