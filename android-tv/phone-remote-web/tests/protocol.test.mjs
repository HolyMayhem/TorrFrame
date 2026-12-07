import {test} from 'node:test';
import assert from 'node:assert/strict';
import {applyEvent} from '../src/protocol.ts';
const state={v:1,epoch:'a',sequence:10,library:[],settings:{revision:4},playback:{position:5},server:{},updates:{}};
test('applies only the next event and preserves other state',()=>{
  const result=applyEvent(state,{v:1,epoch:'a',sequence:11,type:'settings.updated',data:{revision:5}});
  assert.equal(result.state.settings.revision,5);assert.equal(result.state.playback.position,5);assert.equal(result.refresh,false);assert.equal(state.sequence,10);
});
test('ignores stale and duplicate events',()=>assert.deepEqual(applyEvent(state,{v:1,epoch:'a',sequence:9,type:'library.updated',data:['stale']}),{state,refresh:false}));
test('requests a fresh snapshot after a sequence gap',()=>assert.equal(applyEvent(state,{v:1,epoch:'a',sequence:12,type:'settings.updated'}).refresh,true));
test('a restarted server cannot overwrite state with a different epoch',()=>assert.equal(applyEvent(state,{v:1,epoch:'b',sequence:11,type:'library.updated'}).refresh,true));
test('unsupported protocol requires resynchronization',()=>assert.equal(applyEvent(state,{v:2,epoch:'a',sequence:11,type:'library.updated'}).refresh,true));
test('websocket readiness requests a snapshot',()=>assert.equal(applyEvent(state,{v:1,epoch:'a',sequence:10,type:'sync.ready'}).refresh,true));

test('library changes request shared data rather than a second client-owned library',()=>assert.equal(applyEvent(state,{v:1,epoch:'a',sequence:11,type:'library.updated',data:{revision:5}}).refresh,true));

test('catalog list changes advance revision without reloading the entire library',()=>{
 const next=applyEvent(state,{v:1,epoch:'a',sequence:11,type:'catalog.updated'});
 assert.equal(next.refresh,false);assert.equal(next.state.catalogRevision,1);assert.equal(next.state.library,state.library);
});

test('late WebSocket settings cannot roll back a newer HTTP snapshot', () => {
  const result = applyEvent(state, {v: 1, epoch: 'a', sequence: 11,
    type: 'settings.updated', data: {revision: 3}});
  assert.equal(result.state.settings, state.settings);
  assert.equal(result.state.sequence, 11);
});

test('updates progress for the matching torrent and file without refetching the library', () => {
  const item = {hash: 'primary', files: [{hash: 'other', id: 2, position: 0}]};
  const result = applyEvent({...state, library: [item]}, {v: 1, epoch: 'a', sequence: 11,
    type: 'library.progress', data: {hash: 'other', fileId: 2, position: 96, duration: 100, updatedAt: 123}});
  assert.equal(result.refresh, false);
  assert.equal(result.state.library[0].files[0].watchedFraction, 1);
  assert.equal(result.state.library[0].position, 96);
  assert.equal(item.files[0].position, 0);
});

test('shares update progress across snapshots and waits for explicit installation state', () => {
  const update = { availableVersion: '1.9.5', progress: { bytes: 42, total: 100 }, installing: false };
  const received = applyEvent(state, {v: 1, epoch: 'a', sequence: 11, type: 'updates.updated', data: update});
  assert.equal(received.state.updates.progress.bytes, 42);
  const stale = applyEvent(received.state, {v: 1, epoch: 'a', sequence: 10, type: 'updates.updated', data: {}});
  assert.equal(stale.state.updates, update);
  const reconnect = applyEvent(received.state, {v: 1, epoch: 'b', sequence: 11, type: 'sync.ready'});
  assert.equal(reconnect.refresh, true);
  assert.equal(reconnect.state.updates.installing, false);
});
