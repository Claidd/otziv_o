import test from 'node:test';
import assert from 'node:assert/strict';
import { provision, passkeyMapper } from './provision-passkeys.mjs';
import { generationMapper } from './provision.mjs';

function issuer() {
  const state = { browserFlow: 'browser', directGrantFlow: 'direct', webAuthnPolicyPasswordlessRpEntityName: 'Fixture',
    attributes: { 'otziv.security.generation.enabled': 'true', retained: 'yes' } };
  const action = { alias: 'webauthn-register-passwordless', providerId: 'webauthn-register-passwordless',
    enabled: false, defaultAction: false, config: { retained: 'yes' } };
  const clients = ['site', 'mobile'].map(id => ({ id, clientId: id, protocol: 'openid-connect',
    defaultClientScopes:['basic','profile'], standardFlowEnabled: true, enabled: true }));
  const flows = ['browser', 'direct'].map(alias => ({ id: alias, alias, topLevel: true }));
  const mappings = new Map(clients.map(client => [client.id, [{ ...generationMapper, id: 'generation' }]]));
  const server = { features: [{ name: 'PASSKEYS', enabled: true }], protocolMapperTypes: { 'openid-connect': [{ id: passkeyMapper.protocolMapper }] } };
  const writes = [];
  async function request(path, { method = 'GET', body } = {}) {
    const url = path.replace('/admin/realms/fixture', ''), parts = url.split('/');
    if (method !== 'GET') writes.push(method + ' ' + url);
    if (url === '/admin/serverinfo') return structuredClone(server);
    if (!url) {
      if (method === 'PUT') {
        if (Object.keys(body).some(key => key.startsWith('webAuthnPolicyPasswordless'))) {
          assert.equal(body.webAuthnPolicyPasswordlessRpEntityName, 'Fixture', 'Keycloak skips updates that omit the RP display name');
        }
        Object.assign(state, body);
      }
      return structuredClone(state);
    }
    if (url === '/clients') {
      for (const client of clients) client.defaultClientScopes.reverse();
      return structuredClone(clients);
    }
    if (url === '/authentication/required-actions') return [structuredClone(action)];
    if (url === '/authentication/required-actions/' + action.alias) {
      if (method === 'PUT') Object.assign(action, body);
      return structuredClone(action);
    }
    if (url === '/authentication/flows') return structuredClone(flows);
    const flow = flows.find(row => row.id === parts[3]);
    const providerId = flow?.id === 'browser' ? 'otziv-generation-browser-password' : 'otziv-generation-direct-password';
    if (url.startsWith('/authentication/flows/') && parts.length === 4) return structuredClone(flow);
    if (url.endsWith('/executions')) return [{id:flow.id, providerId, level:0, priority:10, requirement:'REQUIRED'}];
    if (url.startsWith('/authentication/executions/')) return { id: flow.id, parentFlow: flow.id, authenticator: providerId, priority: 10 };
    if (url.endsWith('-client-scopes')) return [];
    if (parts[3] === 'protocol-mappers') {
      const current = mappings.get(parts[2]);
      if (method === 'POST') current.push({ ...body, id: 'passkey' });
      if (method === 'DELETE') mappings.set(parts[2], current.filter(mapper => mapper.id !== parts[5]));
      return structuredClone(current.map(({consentRequired, ...mapper}) => ({
        ...mapper, config: { 'introspection.token.claim': mapper.config['access.token.claim'], ...mapper.config }
      })));
    }
    throw Error('Unexpected fixture request ' + method + ' ' + url);
  }
  const plan = passkeys => provision(request, 'fixture', { clientIds: ['mobile','site'], passkeys });
  const apply = (passkeys, expectedPlanHash) => provision(request, 'fixture', { clientIds: ['mobile','site'], passkeys, apply: true, expectedPlanHash });
  const run = async passkeys => apply(passkeys, (await plan(passkeys)).planHash);
  return { action, state, mappings, writes, server, run, plan, apply };
}

test('enrollment requires the hardened provider and preserves the existing password flows', async () => {
  const f = issuer();
  f.server.protocolMapperTypes['openid-connect'] = [];
  await assert.rejects(f.run(true), /passkey_provider_not_installed/);
  assert.equal(f.writes.length, 0);
  f.server.protocolMapperTypes['openid-connect'] = [{ id: passkeyMapper.protocolMapper }];
  const { planHash } = await f.plan(true);
  f.action.config.max_auth_age = '60';
  await assert.rejects(f.apply(true, planHash), /passkey_plan_changed_or_not_reviewed/);
  assert.equal(f.writes.length, 0);
  await f.run(true);
  assert.equal(f.action.config.retained, 'yes');
  assert.equal(f.action.config.max_auth_age, '0');
  assert.equal(f.state.webAuthnPolicyPasswordlessUserVerificationRequirement, 'required');
  assert.equal(f.state.webAuthnPolicyPasswordlessResidentKey, 'required');
  assert.equal(f.state.webAuthnPolicyPasswordlessMediation, 'none');
  assert.equal(f.state.attributes.retained, 'yes');
  assert.equal(f.state.attributes['otziv.security.passkeys.managed'], 'true');
  for (const mappers of f.mappings.values()) assert.equal(mappers.filter(mapper => mapper.protocolMapper === passkeyMapper.protocolMapper).length, 1);
  const count = f.writes.length;
  await f.run(true);
  assert.equal(f.writes.length, count);
  await f.run(false);
  assert.equal(f.state.webAuthnPolicyPasswordlessPasskeysEnabled,false);
  assert.equal(f.action.enabled,false);
  for (const mappers of f.mappings.values()) assert.deepEqual(mappers.map(mapper => mapper.protocolMapper), [generationMapper.protocolMapper]);
  await f.run(true);
  assert.equal(f.action.enabled, true);
});
