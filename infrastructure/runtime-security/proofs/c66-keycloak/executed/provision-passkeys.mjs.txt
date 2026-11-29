import assert from 'node:assert/strict';
import { createHash } from 'node:crypto';
import { provision as provisionGeneration } from './provision.mjs';
export { createAdminRequest } from './provision.mjs';

const register = 'webauthn-register-passwordless';
const protectedForm = 'otziv-generation-browser-password';
export const passkeyMapper = { name: 'otziv protected passkey enrollment', protocol: 'openid-connect',
  protocolMapper: 'otziv-passkey-readiness', consentRequired: false,
  // The 26.7 admin API returns the effective mapper. It materializes the
  // introspection default from access.token.claim even on first read-back.
  config: { 'claim.name': 'otziv_passkeys_ready', 'access.token.claim': 'true', 'introspection.token.claim': 'true' } };
const policy = { webAuthnPolicyPasswordlessPasskeysEnabled: true, webAuthnPolicyPasswordlessResidentKey: 'required',
  webAuthnPolicyPasswordlessUserVerificationRequirement: 'required', webAuthnPolicyPasswordlessMediation: 'none' };
const enc = encodeURIComponent;
function hash(value) {
  return createHash('sha256').update(JSON.stringify(value, (_, field) =>
    field && typeof field === 'object' && !Array.isArray(field)
      ? Object.fromEntries(Object.keys(field).sort().map(key => [key, field[key]])) : field)).digest('hex');
}

const writesClaim = mapper => mapper.protocolMapper === passkeyMapper.protocolMapper ||
  mapper.config?.['claim.name'] === passkeyMapper.config['claim.name'];

// Keycloak 26.7 updates this policy only when the RP display name accompanies
// the request. Other omitted policy fields are reset to server defaults.
function updatedPolicy(realm, updates) {
  assert.ok(realm.webAuthnPolicyPasswordlessRpEntityName, 'passkey_relying_party_name_missing');
  return { ...Object.fromEntries(Object.entries(realm).filter(([key]) => key.startsWith('webAuthnPolicyPasswordless'))), ...updates };
}

async function inspectMapping(request, realmPath, clientId) {
  const path = realmPath + '/clients/' + enc(clientId);
  const mappers = (await request(path + '/protocol-mappers/models')).filter(writesClaim);
  assert.ok(mappers.length <= 1, 'multiple_passkey_mappers');
  if (mappers.length) {
    const { id, ...mapper } = mappers[0];
    // The boolean defaults to false in Keycloak's representation; some admin
    // responses omit that default. Every effective config value still must match.
    assert.equal(hash({consentRequired:false,...mapper}), hash(passkeyMapper), 'unexpected_passkey_mapper');
    assert.ok(id, 'passkey_mapper_id_missing');
  }
  const scopeLists = await Promise.all(['default','optional'].map(kind => request(path + '/' + kind + '-client-scopes')));
  const scopes = new Set(scopeLists.flat().map(scope => scope.id));
  for (const id of scopes) {
    const inherited = await request(realmPath + '/client-scopes/' + enc(id) + '/protocol-mappers/models');
    assert.ok(!inherited.some(writesClaim), 'inherited_passkey_mapper_requires_review');
  }
  return mappers[0]?.id || null;
}

function verifyBrowserFlows(generation, state, clients) {
  const protectedFlows = new Set([generation.flows.find(flow => flow.source === state.browserFlow)?.sourceId]);
  for (const client of clients) {
    assert.ok(client.standardFlowEnabled, 'passkey_client_browser_login_disabled');
    if (client.authenticationFlowBindingOverrides?.browser) protectedFlows.add(client.authenticationFlowBindingOverrides.browser);
  }
  for (const id of protectedFlows) {
    const flow = generation.flows.find(item => item.sourceId === id);
    assert.ok(flow, 'passkey_browser_flow_missing');
    const enabled = [];
    const rows = flow.sourceShape.filter(row => {
      enabled[row.level] = row.requirement !== 'DISABLED' && (row.level === 0 || enabled[row.level - 1]);
      return enabled[row.level];
    });
    assert.ok(rows.some(row => row.provider === protectedForm && row.requirement === 'REQUIRED'), 'protected_passkey_browser_form_missing');
    assert.ok(!rows.some(row => row.provider === 'webauthn-authenticator-passwordless'), 'unprotected_passwordless_execution_requires_review');
  }
}

export async function provision(request, realm, { clientIds, passkeys = true, apply = false, expectedPlanHash } = {}) {
  const on = passkeys === true;
  assert.ok(on || passkeys === false || passkeys === 'off', 'invalid_passkey_mode');
  assert.ok(Array.isArray(clientIds) && clientIds.length && new Set(clientIds).size === clientIds.length, 'protected_client_ids_required');
  const path = '/admin/realms/' + enc(realm), actionPath = path + '/authentication/required-actions/' + register;
  // Keycloak serializes client scope membership from sets. PostgreSQL may return
  // the same assigned scopes in a different order on consecutive admin reads.
  async function generationRequest(endpoint, options) {
    const response = await request(endpoint, options);
    if (endpoint.endsWith('/protocol-mappers/models') && (options?.method || 'GET') === 'GET') {
      return response.map(mapper => ({consentRequired:false,...mapper}));
    }
    if (endpoint !== path + '/clients' || (options?.method || 'GET') !== 'GET') return response;
    return response.map(client => {
      const copy = { ...client };
      for (const key of ['defaultClientScopes', 'optionalClientScopes']) {
        if (Array.isArray(copy[key])) copy[key] = [...copy[key]].sort();
      }
      return copy;
    });
  }
  const state = await request(path);
  const clients = (await request(path + '/clients')).filter(client => clientIds.includes(client.clientId))
    .sort((left, right) => left.id.localeCompare(right.id));
  assert.equal(clients.length, clientIds.length, 'protected_client_missing');
  const actions = (await request(path + '/authentication/required-actions')).filter(action => action.providerId === register);
  assert.ok(actions.length <= 1 && actions.every(action => action.alias === register), 'unexpected_passkey_registration_action');
  let action = actions[0], unregistered;
  if (on && !action) {
    unregistered = (await request(path + '/authentication/unregistered-required-actions')).find(row => row.providerId === register);
    assert.ok(unregistered, 'passkey_registration_provider_unavailable');
  }
  let generation;
  if (on) {
    const server = await request('/admin/serverinfo');
    assert.ok(server.protocolMapperTypes?.['openid-connect']?.some(mapper => mapper.id === passkeyMapper.protocolMapper), 'passkey_provider_not_installed');
    assert.ok(server.features?.some(feature => /^passkeys(?::v\d+)?$/i.test(feature.name) && feature.enabled), 'passkey_server_feature_unavailable');
    generation = await provisionGeneration(generationRequest, realm, { clientIds });
    verifyBrowserFlows(generation, state, clients);
  }
  const mappings = [];
  for (const client of clients) mappings.push({ client: client.id, mapper: await inspectMapping(request, path, client.id) });
  const plan = { schema: 'otziv-protected-passkeys-v1', realm, on, generation: generation?.planHash,
    policy: Object.fromEntries(Object.keys(policy).map(key => [key, state[key]])), managed: state.attributes?.['otziv.security.passkeys.managed'],
    registration: hash(action || unregistered || null), mappings };
  const planHash = hash(plan);
  if (!apply) return { ...plan, planHash, applied: false };
  assert.equal(expectedPlanHash, planHash, 'passkey_plan_changed_or_not_reviewed');
  if (on) {
    await provisionGeneration(generationRequest, realm, { clientIds, apply: true, expectedPlanHash: generation.planHash });
    if (!action) {
      await request(path + '/authentication/register-required-action', { method: 'POST', body: unregistered });
      action = await request(actionPath);
    }
    if (!action.enabled || action.defaultAction || action.config?.max_auth_age !== '0') {
      await request(actionPath, { method: 'PUT', body: { ...action, enabled: true, defaultAction: false, config: { ...action.config, max_auth_age: '0' } } });
    }
    const current = await request(path);
    if (current.attributes?.['otziv.security.passkeys.managed'] !== 'true' || Object.entries(policy).some(([key, val]) => current[key] !== val)) {
      await request(path, { method: 'PUT', body: { ...updatedPolicy(current, policy), attributes: { ...current.attributes, 'otziv.security.passkeys.managed': 'true' } } });
    }
    const active = await request(path), confirmedAction = await request(actionPath);
    assert.ok(Object.entries(policy).every(([key, value]) => active[key] === value) &&
      active.attributes?.['otziv.security.passkeys.managed'] === 'true' && confirmedAction.enabled &&
      !confirmedAction.defaultAction && confirmedAction.config?.max_auth_age === '0', 'passkey_configuration_not_confirmed');
  } else {
    if (state.webAuthnPolicyPasswordlessPasskeysEnabled) await request(path, { method: 'PUT', body: updatedPolicy(state, { webAuthnPolicyPasswordlessPasskeysEnabled: false }) });
    if (action?.enabled) await request(actionPath, { method: 'PUT', body: { ...action, enabled: false, defaultAction: false } });
  }
  for (const { client } of mappings) {
    const prefix = path + '/clients/' + enc(client) + '/protocol-mappers/models';
    const id = await inspectMapping(request, path, client);
    if (on && !id) await request(prefix, { method: 'POST', body: passkeyMapper });
    if (!on && id) await request(prefix + '/' + enc(id), { method: 'DELETE' });
  }
  return { ...plan, planHash, applied: true };
}
