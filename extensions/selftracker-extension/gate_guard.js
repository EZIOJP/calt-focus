// Only a confirmed disabled CALT Gate can start this countdown.
(function (api) {
  const alarm = "calt-gate-disabled";
  const page = api.runtime.getURL("gate-required.html");
  const key = "gateDisabledDeadline";
  const isGate = item => item.type === "extension" && item.name === "CALT Gate (blocker)";
  let pending = Promise.resolve();
  async function check() {
    const gates = (await api.management.getAll()).filter(isGate);
    const state = await api.storage.session.get(key);
    const deadline = state[key];
    if (!gates.length || gates.some(g => g.enabled)) {
      if (deadline) {
        await api.storage.session.remove(key);
        await api.alarms.clear(alarm);
        const warnings = await api.tabs.query({url:page});
        for (const t of warnings) await api.tabs.remove(t.id).catch(()=>{});
      }
      return;
    }
    const windows = await api.windows.getAll({windowTypes:["normal"]});
    if (!windows.length) {
      await api.storage.session.remove(key);
      return;
    }
    if (!deadline) {
      const when = Date.now()+60000;
      await api.tabs.create({windowId:windows[0].id,url:page,active:true});
      await api.storage.session.set({[key]:when});
      api.alarms.create(alarm,{when});
    } else if (Date.now() >= deadline) {
      // Recheck the exact extension before closing each window. Never kill processes.
      await api.storage.session.remove(key);
      for (const w of windows) {
        const current = (await api.management.getAll()).filter(isGate);
        if (!current.length || current.some(g=>g.enabled)) break;
        await api.windows.remove(w.id).catch(()=>{});
      }
    } else {
      api.alarms.create(alarm,{when:deadline});
    }
  }
  function schedule() {
    pending = pending.then(check).catch(e=>console.warn("Gate status unavailable",e.message));
    return pending;
  }
  api.management.onDisabled.addListener(item=>{ if(isGate(item)) schedule(); });
  api.management.onEnabled.addListener(item=>{ if(isGate(item)) schedule(); });
  api.runtime.onStartup.addListener(schedule);
  api.runtime.onInstalled.addListener(schedule);
  api.windows.onCreated.addListener(w=>{if(w.type==="normal") schedule();});
  api.alarms.onAlarm.addListener(a=>{if(a.name===alarm) schedule();});
  api.runtime.onMessage.addListener((msg,sender,reply)=>{
    if(msg?.type!=="GATE_REQUIRED_STATE" || sender.url!==page) return;
    schedule().then(()=>api.storage.session.get(key)).then(s=>reply(s[key]||0));
    return true;
  });
})(chrome);
