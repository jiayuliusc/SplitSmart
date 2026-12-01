const {test} = require('node:test');
const assert = require('node:assert/strict');
const {randomUUID} = require('node:crypto');
const {initializeApp} = require('firebase-admin/app');
const {getFirestore, Timestamp} = require('firebase-admin/firestore');
const {handleRecurringCall} = require('../lib/recurring/handlers');
const {cleanupBatch} = require('../lib/groups/cleanup');

test('creator reviews, posts exactly once, and retains backlog across pauses', async () => {
  assert.equal(process.env.GCLOUD_PROJECT, 'demo-splitsmart');
  assert.match(process.env.FIRESTORE_EMULATOR_HOST || '', /^(127\.0\.0\.1|localhost):8080$/);
  const db = getFirestore(initializeApp({projectId:'demo-splitsmart'}, 'recurring-tests'));
  const owner = randomUUID(), member = randomUUID(), groupId = randomUUID();
  const group = db.doc('groups/' + groupId);
  const now = Timestamp.now();
  await Promise.all([owner, member].map(uid => db.doc('users/' + uid).set({schemaVersion:1})));
  await group.set({schemaVersion:1,status:'ACTIVE',ownerId:owner,memberIds:[owner,member],revision:1,createdAt:now,updatedAt:now});
  let day = '2024-01-31', revision = 1, version = 0, billId;
  const call = (op, data, uid = owner) => handleRecurringCall(db,{uid},op,{schemaVersion:1,groupId,...data},new Date(day + 'T12:00:00Z'));
  const request = extra => ({requestId:randomUUID(),expectedRevision:String(revision),...(billId ? {billId,expectedTemplateVersion:String(version)} : {}),...extra});
  const write = async (op, extra) => {
    const result = await call(op,request(extra));
    revision = Number(result.groupRevision);
    version++;
    return result.value;
  };
  const draft = {title:'Rent',amountCents:'1000',payerId:owner,participantIds:[owner,member].sort(),splitMethod:'EQUAL',splitInputs:[],category:'HOUSING'};
  for (const invalid of [{timeZone:'Fake/Zone'},{firstDueDate:'2023-01-01'},{firstDueDate:'2024-02-30'},{frequency:'DAILY'}]) {
    await assert.rejects(call('createRecurringBill',request({draft,firstDueDate:day,timeZone:'UTC',frequency:'MONTHLY',...invalid})),{code:'VALIDATION'});
  }
  const bill = await write('createRecurringBill',{draft,firstDueDate:day,timeZone:'UTC',frequency:'MONTHLY'});
  billId = bill.billId;
  const detail = () => call('getRecurringBillDetail',{billId,cursor:''},member);
  assert.equal((await detail()).occurrences.length,0);
  assert.equal((await call('getRecurringBills',{cursor:''},member)).bills.length,1);
  const outsider = randomUUID();
  await db.doc('users/'+outsider).set({schemaVersion:1});
  await assert.rejects(call('getRecurringBills',{cursor:''},outsider),{code:'PERMISSION_DENIED'});
  assert.equal((await group.get()).get('revision'),revision);
  assert.equal((await group.collection('expenses').get()).size,0);
  await assert.rejects(call('postRecurringOccurrence',request({scheduledDate:day,reviewedDraft:draft})),{code:'CONFLICT'});
  await assert.rejects(call('prepareRecurringOccurrence',request({scheduledDate:day}),member),{code:'PERMISSION_DENIED'});
  await write('prepareRecurringOccurrence',{scheduledDate:day});
  await write('updateRecurringBill',{defaultDraft:{...draft,amountCents:'1500'}});
  assert.equal((await detail()).occurrences[0].defaultDraft.amountCents,'1000');
  const repeated = await call('prepareRecurringOccurrence',request({scheduledDate:day}));
  assert.equal(Number(repeated.groupRevision),revision);
  const malformed = {...draft,splitMethod:'EXACT',splitInputs:draft.participantIds.map(participantId=>({participantId,amountCents:'1'}))};
  await assert.rejects(call('postRecurringOccurrence',request({scheduledDate:day,reviewedDraft:malformed})),{code:'VALIDATION'});
  assert.equal((await detail()).occurrences[0].state,'PENDING');
  const post = request({scheduledDate:day,reviewedDraft:{...draft,amountCents:'2000'}});
  const requests = [post,{...post,requestId:randomUUID()}];
  const responses = await Promise.allSettled(requests.map(payload=>call('postRecurringOccurrence',payload)));
  assert.equal(responses.filter(r=>r.status==='fulfilled').length,1);
  const success = responses.find(r=>r.status==='fulfilled').value;
  assert.deepEqual(await call('postRecurringOccurrence',requests[responses.findIndex(r=>r.status==='fulfilled')]),success);
  assert.equal(responses.find(r=>r.status==='rejected').reason.code,'CONFLICT');
  revision++; version++;
  const expenses = await group.collection('expenses').get();
  assert.equal(expenses.size,1);
  assert.equal(expenses.docs[0].get('localDate'),day);
  await expenses.docs[0].ref.delete();
  assert.equal((await detail()).occurrences[0].expenseDeleted,true);
  day = '2024-03-31';
  await write('setRecurringBillState',{action:'PAUSE'});
  day = '2024-08-31';
  assert.equal((await detail()).bill.dueCount,2);
  await write('setRecurringBillState',{action:'RESUME'});
  await write('skipRecurringOccurrence',{scheduledDate:'2024-02-29'});
  await write('skipRecurringOccurrence',{scheduledDate:'2024-03-31'});
  assert.equal((await detail()).bill.nextDueDate,'2024-09-30');
  day = '2024-10-31';
  await write('prepareRecurringOccurrence',{scheduledDate:'2024-09-30'});
  await write('setRecurringBillState',{action:'PAUSE'});
  await write('setRecurringBillState',{action:'END'});
  assert.equal((await detail()).occurrences[0].state,'SKIPPED');
  const template = group.collection('recurringBills').doc(billId);
  const filler = db.batch();
  const billData = (await template.get()).data();
  const occurrence = (await template.collection('occurrences').doc('2024-01-31').get()).data();
  const extraBills = [];
  for (let i=0; i<51; i++) {
    const ref = group.collection('recurringBills').doc('testpage_'+i);
    filler.set(ref,billData);
    extraBills.push(ref);
    const scheduledDate = new Date(Date.UTC(2020,0,1+i)).toISOString().slice(0,10);
    filler.set(template.collection('occurrences').doc(scheduledDate),{...occurrence,state:'SKIPPED',expenseId:null,scheduledDate});
  }
  await filler.commit();
  const first = await call('getRecurringBills',{cursor:''},member);
  const second = await call('getRecurringBills',{cursor:first.nextCursor},member);
  assert.equal(first.bills.length,50);
  assert.equal(second.bills.length,2);
  assert.equal(second.nextCursor,'');
  const history = await detail();
  assert.equal(history.occurrences.length,50);
  const older = await call('getRecurringBillDetail',{billId,cursor:history.nextCursor},member);
  assert.ok(history.nextCursor > older.occurrences[0].scheduledDate);
  assert.equal(older.nextCursor,'');
  const removeFixtures = db.batch();
  extraBills.forEach(ref => removeFixtures.delete(ref));
  await removeFixtures.commit();
  await group.update({status:'DELETING'});
  await assert.rejects(call('getRecurringBills',{cursor:''}),{code:'GROUP_DELETING'});
  await db.doc('groupDeletionJobs/'+groupId).set({status:'DELETING',schemaVersion:1,ownerId:owner});
  await cleanupBatch(db,groupId);
  while (!await cleanupBatch(db,groupId)) {}
  assert.equal((await template.get()).exists,false);
  for (const collection of ['occurrences','segments']) assert.equal((await template.collection(collection).get()).size,0);
});

test('callable authentication, membership and creator permissions', async () => {
  assert.equal(process.env.GCLOUD_PROJECT,'demo-splitsmart');
  assert.match(process.env.FIREBASE_AUTH_EMULATOR_HOST || '',/^(127\.0\.0\.1|localhost):9099$/);
  const {randomInt} = require('node:crypto');
  const call = async (user, op, data) => {
    const result = await fetch('http://127.0.0.1:5001/demo-splitsmart/us-central1/'+op,{
      method:'POST',headers:{'Content-Type':'application/json',...(user ? {Authorization:'Bearer '+user.idToken} : {})},
      body:JSON.stringify({data:{schemaVersion:1,...data}})});
    return result.json();
  };
  const account = async (profile) => {
    const email = 'bills-'+randomUUID()+'@usc.edu';
    const response = await fetch('http://127.0.0.1:9099/identitytoolkit.googleapis.com/v1/accounts:signUp?key=demo-key',{
      method:'POST',headers:{'Content-Type':'application/json'},body:JSON.stringify({email,password:'test-password',returnSecureToken:true})});
    const user = await response.json();
    if (profile) assert.ok((await call(user,'completeProfile',{requestId:randomUUID(),profile:{name:'Bill user',uscId:String(randomInt(1000000000,9999999999))}})).result);
    return user;
  };
  const [owner,member,outsider,unregistered] = await Promise.all([true,true,true,false].map(account));
  const groupId = (await call(owner,'createGroup',{requestId:randomUUID(),draft:{name:'Recurring group'}})).result.value.groupId;
  await call(owner,'addGroupMember',{requestId:randomUUID(),groupId,expectedRevision:'1',email:member.email});
  const filter = {groupId,cursor:''};
  assert.equal((await call(null,'getRecurringBills',filter)).error.status,'UNAUTHENTICATED');
  assert.equal((await call(outsider,'getRecurringBills',filter)).error.details.code,'PERMISSION_DENIED');
  assert.equal((await call(unregistered,'getRecurringBills',filter)).error.details.code,'NOT_FOUND');
  const draft = {title:'Future',amountCents:'100',payerId:owner.localId,participantIds:[owner.localId,member.localId],splitMethod:'EQUAL',category:'OTHER',splitInputs:[]};
  const created = (await call(owner,'createRecurringBill',{requestId:randomUUID(),groupId,expectedRevision:'2',draft,frequency:'WEEKLY',timeZone:'UTC',firstDueDate:'9999-01-01'})).result;
  assert.equal(created.value.dueCount,0);
  assert.equal((await call(member,'getRecurringBills',filter)).result.bills.length,1);
  const action = {groupId,billId:created.value.billId,expectedTemplateVersion:'1',expectedRevision:'3',scheduledDate:'9999-01-01',requestId:randomUUID()};
  assert.equal((await call(member,'prepareRecurringOccurrence',action)).error.details.code,'PERMISSION_DENIED');
  assert.equal((await call(owner,'prepareRecurringOccurrence',action)).error.details.code,'CONFLICT');
});

test('competing resolutions, stale actions, financial bounds and version exhaustion', async t => {
  assert.equal(process.env.GCLOUD_PROJECT,'demo-splitsmart');
  assert.match(process.env.FIRESTORE_EMULATOR_HOST || '',/^(127\.0\.0\.1|localhost):8080$/);
  const db = getFirestore(initializeApp({projectId:'demo-splitsmart'},'recurring-races'));
  const date = '2026-01-01', instant = new Date(date+'T12:00Z');
  for (const competitor of ['SKIP','END','EDIT','OVERFLOW','EXHAUSTED']) await t.test(competitor,async () => {
    const actor = {uid:randomUUID()}, other = randomUUID(), groupId = randomUUID();
    const ref = db.doc('groups/'+groupId);
    await Promise.all([ref.set({schemaVersion:1,ownerId:actor.uid,memberIds:[actor.uid,other],status:'ACTIVE',revision:1}),
      db.doc('users/'+actor.uid).set({schemaVersion:1})]);
    const call = (name,data) => handleRecurringCall(db,actor,name,{schemaVersion:1,groupId,...data},instant);
    const draft = {title:'A',amountCents:'200',payerId:actor.uid,participantIds:[actor.uid,other],splitMethod:'EQUAL',category:'OTHER',splitInputs:[]};
    const billId = (await call('createRecurringBill',{draft,expectedRevision:'1',requestId:randomUUID(),firstDueDate:date,timeZone:'UTC',frequency:'MONTHLY'})).value.billId;
    const payload = (version,revision,extra) => ({billId,expectedTemplateVersion:String(version),expectedRevision:String(revision),requestId:randomUUID(),...extra});
    const rejected = payload(2,3,{scheduledDate:date,reviewedDraft:draft});
    await assert.rejects(call('postRecurringOccurrence',rejected),{code:'CONFLICT'});
    await call('prepareRecurringOccurrence',payload(1,2,{scheduledDate:date}));
    await assert.rejects(call('postRecurringOccurrence',rejected),{code:'CONFLICT'});
    await assert.rejects(call('updateRecurringBill',payload(1,3,{defaultDraft:draft})),{code:'CONFLICT'});
    const template = ref.collection('recurringBills').doc(billId);
    const post = () => call('postRecurringOccurrence',payload(2,3,{scheduledDate:date,reviewedDraft:draft}));
    if (competitor==='EXHAUSTED') {
      await template.update({templateVersion:Number.MAX_SAFE_INTEGER});
      await assert.rejects(call('updateRecurringBill',payload(Number.MAX_SAFE_INTEGER,3,{defaultDraft:draft})),{code:'OUT_OF_RANGE'});
      await ref.update({revision:Number.MAX_SAFE_INTEGER});
      await assert.rejects(call('updateRecurringBill',payload(Number.MAX_SAFE_INTEGER,Number.MAX_SAFE_INTEGER,{defaultDraft:draft})),{code:'OUT_OF_RANGE'});
      return;
    }
    if (competitor==='OVERFLOW') {
      const amount = String(Number.MAX_SAFE_INTEGER);
      const shares = [{participantId:actor.uid,amountCents:0},{participantId:other,amountCents:Number(amount)}];
      const now = Timestamp.fromDate(instant);
      await ref.collection('expenses').doc('prior').set({schemaVersion:1,currency:'USD',title:'Prior',creatorId:actor.uid,payerId:actor.uid,
        amountCents:Number(amount),participantIds:[actor.uid,other],splitMethod:'EXACT',category:'OTHER',shares,localDate:date,createdAt:now,updatedAt:now});
      await assert.rejects(post(),{code:'OUT_OF_RANGE'});
      assert.equal((await ref.get()).get('revision'),3);
      assert.equal((await ref.collection('expenses').get()).size,1);
      assert.equal((await template.collection('occurrences').doc(date).get()).get('state'),'PENDING');
      return;
    }
    const rival = competitor==='END' ? ['setRecurringBillState',{action:'END'}] :
      competitor==='EDIT' ? ['updateRecurringBill',{defaultDraft:{...draft,title:'Edited'}}] : ['skipRecurringOccurrence',{scheduledDate:date}];
    const [posted, alternative] = await Promise.allSettled([post(),call(rival[0],payload(2,3,rival[1]))]);
    assert.equal([posted,alternative].filter(r=>r.status==='fulfilled').length,1);
    assert.equal([posted,alternative].find(r=>r.status==='rejected').reason.code,'CONFLICT');
    const detail = await call('getRecurringBillDetail',{billId,cursor:''});
    assert.equal(detail.revision,'4');
    assert.equal(detail.occurrences[0].state,posted.status==='fulfilled'?'POSTED':competitor==='EDIT'?'PENDING':'SKIPPED');
    assert.equal((await ref.collection('expenses').get()).size,posted.status==='fulfilled'?1:0);
  });
});
