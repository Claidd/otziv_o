// An origin-local UI preference. The issuer verifies every WebAuthn response.
const prefix = "otziv.passkey.device.v1.";

export function familiarDevice(realm) {
    try {
        return localStorage.getItem(prefix + realm) === "1";
    } catch {
        return false;
    }
}

export function rememberDevice(realm, attachment) {
    if (attachment === "cross-platform") return;
    try {
        localStorage.setItem(prefix + realm, "1");
    } catch {
        // Sign-in and registration also work with storage disabled.
    }
}

const registration = document.querySelector("form#register[data-realm]");
registration?.addEventListener("submit", () => {
    const fields = registration.elements;
    if (fields.publicKeyCredentialId.value && fields.attestationObject.value && fields.clientDataJSON.value) {
        rememberDevice(registration.dataset.realm, fields.authenticatorAttachment.value);
    }
});
