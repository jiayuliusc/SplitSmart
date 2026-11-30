const assert = require('node:assert/strict');
const {test} = require('node:test');
const {randomUUID, randomInt} = require('node:crypto');
const {initializeApp} = require('firebase-admin/app');
const {getFirestore, Timestamp} = require('firebase-admin/firestore');
assert.equal(process.env.GCLOUD_PROJECT, 'demo-splitsmart');
assert.match(process.env.FIRESTORE_EMULATOR_HOST || '', /^(127\.0\.0\.1|localhost):8080$/);
assert.match(process.env.FIREBASE_AUTH_EMULATOR_HOST || '', /^(127\.0\.0\.1|localhost):9099$/);
const db = getFirestore(initializeApp({projectId: 'demo-splitsmart'}, 'reminder-tests'));
const mutation = () => ({schemaVersion: 1, requestId: randomUUID()});
async function call(actor, name, data) {
  const response = await fetch(`http://127.0.0.1:5001/demo-splitsmart/us-central1/${name}`, {
    method: 'POST', headers: {'Content-Type': 'application/json', ...(actor ? {Authorization: `Bearer ${actor.token}`} : {})},
    body: JSON.stringify({data}), signal: AbortSignal.timeout(30000),
  });
  const body = await response.json();
  return body.error ? {error: body.error.details?.code || body.error.status} : {value: body.result};
}
async function ok(actor, name, data) { const result = await call(actor, name, data); assert.ok(result.value, JSON.stringify(result)); return result.value; }
async function denied(actor, name, data, code) { assert.equal((await call(actor, name, data)).error, code); }
async function user(name, profile = true) {
  const email = `reminder-${randomUUID()}@usc.edu`;
  const response = await fetch('http://127.0.0.1:9099/identitytoolkit.googleapis.com/v1/accounts:signUp?key=demo-key', {
    method: 'POST', headers: {'Content-Type': 'application/json'}, body: JSON.stringify({email, password: 'demo-password', returnSecureToken: true}),
  });
  const auth = await response.json(); assert.ok(auth.idToken);
  const result = {uid: auth.localId, token: auth.idToken, email};
  if (profile) await ok(result, 'completeProfile', {...mutation(), profile: {name, uscId: String(randomInt(1000000000, 9999999999))}});
  return result;
}
test('reminders: complete two-account flow, access control, retries and persistence', async t => {
  const alice = await user('Alice'), bob = await user('Bob'), outsider = await user('Outsider'), incomplete = await user('Incomplete', false);
  const group = (await ok(alice, 'createGroup', {...mutation(), draft: {name: 'Reminder apartment'}})).value;
  const groupId = group.groupId;
  await ok(alice, 'addGroupMember', {...mutation(), groupId, expectedRevision: '1', email: bob.email});
  const send = (extra = {}) => ({...mutation(), groupId, recipientId: bob.uid, expectedRevision: '3', ...extra});
  const inbox = actor => ok(actor, 'getReceivedReminders', {schemaVersion: 1});
  const expense = (await ok(alice, 'createExpense', {...mutation(), groupId, expectedRevision: '2', localDate: '2026-11-30',
    draft: {title: 'Dinner', amountCents: '5000', payerId: alice.uid, participantIds: [alice.uid, bob.uid].sort(),
      splitMethod: 'EQUAL', category: 'FOOD', splitInputs: []}})).value;
  let created, request;
  await t.test('authentication, membership, debt direction and strict input', async () => {
    await denied(null, 'sendPaymentReminder', send(), 'UNAUTHENTICATED');
    await denied(outsider, 'sendPaymentReminder', send(), 'PERMISSION_DENIED');
    await denied(incomplete, 'sendPaymentReminder', send(), 'NOT_FOUND');
    await denied(alice, 'sendPaymentReminder', send({recipientId: alice.uid}), 'VALIDATION');
    await denied(alice, 'sendPaymentReminder', send({recipientId: outsider.uid}), 'VALIDATION');
    await denied(bob, 'sendPaymentReminder', send({recipientId: alice.uid}), 'VALIDATION');
    await denied(alice, 'sendPaymentReminder', send({expectedRevision: '2'}), 'CONFLICT');
    for (const extra of [{amountCents: '1'}, {senderId: bob.uid}, {senderName: 'Fake'}]) {
      await denied(alice, 'sendPaymentReminder', send(extra), 'VALIDATION');
    }
    await denied(null, 'getReceivedReminders', {schemaVersion: 1}, 'UNAUTHENTICATED');
    await denied(incomplete, 'getReceivedReminders', {schemaVersion: 1}, 'NOT_FOUND');
    await denied(alice, 'getReceivedReminders', {schemaVersion: 1, recipientId: bob.uid}, 'VALIDATION');
    assert.deepEqual((await inbox(bob)).reminders, []);
  });
  const before = (await db.doc(`groups/${groupId}`).get()).data();
  await t.test('send snapshots authoritative amount and concurrent retries create once', async () => {
    request = send();
    const responses = await Promise.all([ok(alice, 'sendPaymentReminder', request), ok(alice, 'sendPaymentReminder', request)]);
    assert.deepEqual(responses[0], responses[1]); created = responses[0].value;
    assert.equal(created.senderId, alice.uid); assert.equal(created.recipientId, bob.uid);
    assert.equal(created.senderName, 'Alice'); assert.equal(created.groupName, 'Reminder apartment');
    assert.equal(created.amountCents, '2500'); assert.equal(created.isRead, false);
    assert.equal((await db.collection('reminders').where('groupId', '==', groupId).get()).size, 1);
    assert.equal((await db.doc(`reminders/${created.reminderId}`).get()).get('amountCents'), 2500);
    await denied(alice, 'sendPaymentReminder', {...request, recipientId: outsider.uid}, 'IDEMPOTENCY_MISMATCH');
    assert.deepEqual((await db.doc(`groups/${groupId}`).get()).data(), before);
  });
  await t.test('only recipient can receive and change read state; repeated requests replay', async () => {
    assert.deepEqual((await inbox(alice)).reminders, []); assert.deepEqual((await inbox(outsider)).reminders, []);
    assert.deepEqual((await inbox(bob)).reminders, [created]);
    const mark = {...mutation(), reminderId: created.reminderId, isRead: true};
    await denied(null, 'setReminderReadState', mark, 'UNAUTHENTICATED');
    await denied(incomplete, 'setReminderReadState', mark, 'NOT_FOUND');
    await denied(alice, 'setReminderReadState', mark, 'PERMISSION_DENIED');
    await denied(outsider, 'setReminderReadState', mark, 'PERMISSION_DENIED');
    await denied(bob, 'setReminderReadState', {...mark, isRead: 'true'}, 'VALIDATION');
    await denied(bob, 'setReminderReadState', {...mark, amountCents: '1'}, 'VALIDATION');
    await denied(bob, 'setReminderReadState', {...mutation(), reminderId: 'missing', isRead: true}, 'NOT_FOUND');
    const read = await ok(bob, 'setReminderReadState', mark);
    assert.equal(read.value.isRead, true);
    assert.deepEqual(await ok(bob, 'setReminderReadState', mark), read);
    assert.equal((await inbox(bob)).reminders[0].isRead, true);
    await ok(bob, 'setReminderReadState', {...mutation(), reminderId: created.reminderId, isRead: false});
    // An old retry must not overwrite a newer explicit unread action.
    await ok(bob, 'setReminderReadState', mark);
    assert.equal((await inbox(bob)).reminders[0].isRead, false);
    assert.deepEqual((await db.doc(`groups/${groupId}`).get()).data(), before);
  });
  await t.test('direct client document reads and writes remain denied', async () => {
    const url = `http://127.0.0.1:8080/v1/projects/demo-splitsmart/databases/(default)/documents/reminders/${created.reminderId}`;
    for (const actor of [alice, bob, outsider]) {
      assert.equal((await fetch(url, {headers: {Authorization: `Bearer ${actor.token}`}})).status, 403);
      assert.equal((await fetch(url, {method: 'PATCH', headers: {Authorization: `Bearer ${actor.token}`, 'Content-Type': 'application/json'},
        body: JSON.stringify({fields: {isRead: {booleanValue: true}}})})).status, 403);
    }
  });
  await t.test('complete inbox has deterministic tie ordering and multiple groups', async () => {
    const another = (await ok(alice, 'createGroup', {...mutation(), draft: {name: 'Second group'}})).value;
    await ok(alice, 'addGroupMember', {...mutation(), groupId: another.groupId, expectedRevision: '1', email: bob.email});
    await ok(alice, 'createExpense', {...mutation(), groupId: another.groupId, expectedRevision: '2', localDate: '2026-11-30',
      draft: {title: 'Taxi', amountCents: '1000', payerId: alice.uid, participantIds: [alice.uid, bob.uid].sort(), splitMethod: 'EQUAL', category: 'OTHER', splitInputs: []}});
    const second = (await ok(alice, 'sendPaymentReminder', send({groupId: another.groupId}))).value;
    const timestamp = Timestamp.fromMillis(1800000000000);
    await db.doc(`reminders/${created.reminderId}`).update({createdAt: timestamp});
    await db.doc(`reminders/${second.reminderId}`).update({createdAt: timestamp});
    const rows = (await inbox(bob)).reminders;
    assert.equal(rows.length, 2);
    assert.deepEqual(rows.map(r => r.reminderId), [created.reminderId, second.reminderId].sort().reverse());
  });
  await t.test('payment and group deletion preserve historical reminder and block new sends', async () => {
    await ok(bob, 'createSettlement', {...mutation(), groupId, expectedRevision: '3', localDate: '2026-11-30', draft: {payeeId: alice.uid, amountCents: '2500'}});
    await denied(alice, 'sendPaymentReminder', send(), 'CONFLICT');
    await denied(alice, 'sendPaymentReminder', send({expectedRevision: '4'}), 'VALIDATION');
    const historical = (await inbox(bob)).reminders.find(r => r.reminderId === created.reminderId);
    assert.equal(historical.amountCents, '2500');
    assert.equal((await db.doc(`groups/${groupId}/expenses/${expense.expenseId}`).get()).get('amountCents'), 5000);
    await ok(alice, 'deleteGroup', {...mutation(), groupId, expectedRevision: '4'});
    const rejected = await call(alice, 'sendPaymentReminder', send({expectedRevision: '5'}));
    assert.ok(['NOT_FOUND', 'GROUP_DELETING'].includes(rejected.error));
    await ok(bob, 'setReminderReadState', {...mutation(), reminderId: created.reminderId, isRead: true});
    assert.equal((await inbox(bob)).reminders.find(r => r.reminderId === created.reminderId).isRead, true);
    assert.deepEqual(await ok(alice, 'sendPaymentReminder', request), {schemaVersion: 1, requestId: request.requestId, value: created});
  });
});
