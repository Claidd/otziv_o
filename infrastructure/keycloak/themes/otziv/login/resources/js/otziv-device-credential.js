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

const registration = document.querySelector("form#register[data-realm]");
registration?.addEventListener("submit", () => {
    const fields = registration.elements;
    if (fields.publicKeyCredentialId.value && fields.attestationObject.value && fields.clientDataJSON.value) {
        const { realm, username, userId } = registration.dataset;
        rememberDevice(realm, fields.authenticatorAttachment.value,
            fields.publicKeyCredentialId.value, userId, { registeredUsername: username });
    }
});
