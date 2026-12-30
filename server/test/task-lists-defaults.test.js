import { test } from "node:test";
import assert from "node:assert/strict";
import { createApp } from "../src.js";

const dates = {
  start: Date.UTC(2026, 9, 22, 14),
  end: Date.UTC(2026, 9, 22, 15),
};

async function harness(t) {
  const app = createApp({ accounts: "local", dbPath: ":memory:" });
  await new Promise((resolve) => app.server.listen(0, "127.0.0.1", resolve));
  t.after(() => app.close());
  const base = `http://127.0.0.1:${app.server.address().port}`;
  const request = async (method, path, data, token) => {
    const res = await fetch(base + path, {
      method,
      headers: {
        "Content-Type": "application/json",
        ...(token ? { Authorization: `Bearer ${token}` } : {}),
      },
      body: data === undefined ? undefined : JSON.stringify(data),
    });
    return { status: res.status, body: await res.json() };
  };
  const account = await request("POST", "/api/v1/register", {
    email: "test@example.com",
    password: "test-password-123",
  });
  assert.equal(account.status, 200);
  const token = account.body.token;
  const call = (method, path, data) =>
    request(method, `/api/v1/${path}`, data, token);
  const apiToken = (await call("POST", "tokens", { name: "MCP" })).body.token;
  const mcpRequest = (body) =>
    request("POST", "/mcp", body, apiToken);
  const init = await mcpRequest({
    jsonrpc: "2.0",
    id: 1,
    method: "initialize",
    params: {
      protocolVersion: "2025-06-18",
      capabilities: {},
      clientInfo: { name: "test", version: "1" },
    },
  });
  assert.equal(init.status, 200);
  const mcp = async (name, args) => {
    const res = await mcpRequest({
      jsonrpc: "2.0",
      id: Math.floor(Math.random() * 1e6),
      method: "tools/call",
      params: { name, arguments: args },
    });
    assert.equal(res.status, 200);
    assert.equal(
      Boolean(res.body.result.isError),
      false,
      res.body.result.content?.[0]?.text,
    );
    return JSON.parse(res.body.result.content[0].text);
  };
  return { call, mcp };
}

test("REST and MCP event creation inherits calendar defaults and allows overrides", async (t) => {
  const { call, mcp } = await harness(t);
  const calendar = await call("POST", "calendars", {
    id: "defaults",
    name: "Defaults",
    defaultReminders: [30, 60, 90],
    defaultImportance: "HIGH",
  });
  assert.equal(calendar.status, 201);

  const inherited = await call("POST", "events", {
    calendarId: "defaults",
    title: "Inherited",
    ...dates,
  });
  assert.equal(inherited.status, 201);
  assert.deepEqual(inherited.body.data.reminders, [30, 60, 90]);
  assert.equal(inherited.body.data.importance, "HIGH");

  const overridden = await call("POST", "events", {
    calendarId: "defaults",
    title: "Overridden",
    reminders: [],
    importance: null,
    ...dates,
  });
  assert.equal(overridden.status, 201);
  assert.deepEqual(overridden.body.data.reminders, []);
  assert.equal(overridden.body.data.importance, null);

  const task = await call("POST", "events", {
    calendarId: "defaults",
    title: "Task",
    kind: "TASK",
    ...dates,
  });
  assert.equal(task.status, 201);
  assert.deepEqual(task.body.data.reminders, []);
  assert.equal(task.body.data.importance, null);

  const mcpInherited = await mcp("create_event", {
    calendarId: "defaults",
    title: "MCP inherited",
    start: dates.start,
    end: dates.end,
  });
  assert.deepEqual(mcpInherited.reminders, [30, 60, 90]);
  assert.equal(mcpInherited.importance, "HIGH");

  const mcpOverridden = await mcp("create_event", {
    calendarId: "defaults",
    title: "MCP override",
    start: dates.start,
    end: dates.end,
    reminders: [],
    importance: null,
  });
  assert.deepEqual(mcpOverridden.reminders, []);
  assert.equal(mcpOverridden.importance, null);

  const plain = await call("POST", "calendars", {
    id: "plain",
    name: "Plain",
  });
  assert.equal(plain.status, 201);
  const noDefaults = await call("POST", "events", {
    calendarId: "plain",
    title: "No defaults",
    ...dates,
  });
  assert.equal(noDefaults.status, 201);
  assert.deepEqual(noDefaults.body.data.reminders, []);
  assert.equal(noDefaults.body.data.importance, null);
});

test("updating calendar default reminders updates future non-task events", async (t) => {
  const { call } = await harness(t);
  const calendar = await call("POST", "calendars", {
    id: "work",
    name: "Work",
    defaultReminders: [30],
  });
  assert.equal(calendar.status, 201);
  const future = {
    start: Date.UTC(2035, 0, 10, 9),
    end: Date.UTC(2035, 0, 10, 10),
  };
  const past = {
    start: Date.UTC(2020, 0, 10, 9),
    end: Date.UTC(2020, 0, 10, 10),
  };
  const make = async (id, data) => {
    const response = await call("POST", "events", {
      id,
      calendarId: "work",
      title: id,
      ...data,
    });
    assert.equal(response.status, 201);
    return response.body;
  };

  const futureEvent = await make("future", future);
  const custom = await make("custom", { ...future, reminders: [10] });
  const matching = await make("matching", { ...future, reminders: [45, 60] });
  const pastEvent = await make("past", past);
  const recurringOpen = await make("recurring-open", {
    ...past,
    recurrence: "WEEKLY",
    recurrenceUntil: null,
  });
  const recurringPast = await make("recurring-past", {
    ...past,
    recurrence: "WEEKLY",
    recurrenceUntil: Math.floor(Date.UTC(2020, 5, 1) / 86400000),
  });
  const task = await make("task", {
    ...future,
    kind: "TASK",
    reminders: [0],
  });

  const before = await call("POST", "sync", { cursor: 0, changes: [] });
  const updated = await call("PATCH", "calendars/work", {
    version: calendar.body.version,
    defaultReminders: [45, 60],
  });
  assert.equal(updated.status, 200);

  const afterFuture = await call("GET", "events/future");
  assert.deepEqual(afterFuture.body.data.reminders, [45, 60]);
  assert(afterFuture.body.version > futureEvent.version);
  const afterCustom = await call("GET", "events/custom");
  assert.deepEqual(afterCustom.body.data.reminders, [45, 60]);
  assert(afterCustom.body.version > custom.version);
  const afterMatching = await call("GET", "events/matching");
  assert.deepEqual(afterMatching.body.data.reminders, [45, 60]);
  assert.equal(afterMatching.body.version, matching.version);
  const afterPast = await call("GET", "events/past");
  assert.deepEqual(afterPast.body.data.reminders, [30]);
  assert.equal(afterPast.body.version, pastEvent.version);
  const afterOpen = await call("GET", "events/recurring-open");
  assert.deepEqual(afterOpen.body.data.reminders, [45, 60]);
  assert(afterOpen.body.version > recurringOpen.version);
  const afterPastRecurring = await call("GET", "events/recurring-past");
  assert.deepEqual(afterPastRecurring.body.data.reminders, [30]);
  assert.equal(afterPastRecurring.body.version, recurringPast.version);
  const afterTask = await call("GET", "events/task");
  assert.deepEqual(afterTask.body.data.reminders, [0]);
  assert.equal(afterTask.body.version, task.version);

  const delta = await call("POST", "sync", {
    cursor: before.body.cursor,
    changes: [],
  });
  const changedIds = new Set(delta.body.records.map((record) => record.id));
  for (const id of ["future", "custom", "recurring-open"]) {
    assert(changedIds.has(id), `${id} should appear in sync updates`);
  }
  assert(!changedIds.has("past"));
  assert(!changedIds.has("task"));
});

test("task lists support REST and sync CRUD, capability gating, and legacy taskListId updates", async (t) => {
  const { call } = await harness(t);
  const calendar = await call("POST", "calendars", {
    id: "personal",
    name: "Personal",
  });
  assert.equal(calendar.status, 201);

  const created = await call("POST", "task-lists", {
    id: "errands",
    name: "Errands",
    sortOrder: 5,
  });
  assert.equal(created.status, 201);
  assert.equal(created.body.kind, "taskList");
  assert.deepEqual(created.body.data, { name: "Errands", sortOrder: 5 });
  const defaultOrder = await call("POST", "task-lists", {
    name: "Default order",
  });
  assert.equal(defaultOrder.status, 201);
  assert.equal(defaultOrder.body.data.sortOrder, 0);
  assert.equal((await call("POST", "task-lists", { name: "  " })).status, 400);
  assert.equal(
    (await call("POST", "task-lists", { name: "Bad", sortOrder: -1 })).status,
    400,
  );
  assert.equal(
    (await call("POST", "task-lists", { name: "Bad", sortOrder: 100001 })).status,
    400,
  );
  assert.equal(
    (await call("POST", "task-lists", { name: "x".repeat(201) })).status,
    400,
  );

  const listed = await call("GET", "task-lists");
  assert.equal(listed.status, 200);
  assert(listed.body.records.some((record) => record.id === "errands"));
  assert.equal(
    (await call("GET", "task-lists/errands")).body.data.name,
    "Errands",
  );
  const updated = await call("PUT", "task-lists/errands", {
    version: created.body.version,
    name: "Chores",
    sortOrder: 10,
  });
  assert.equal(updated.status, 200);
  assert.deepEqual(updated.body.data, { name: "Chores", sortOrder: 10 });

  const task = await call("POST", "events", {
    id: "task",
    calendarId: "personal",
    title: "Task",
    kind: "TASK",
    taskListId: "errands",
    ...dates,
  });
  assert.equal(task.status, 201);
  assert.equal(task.body.data.taskListId, "errands");
  const event = await call("POST", "events", {
    id: "event",
    calendarId: "personal",
    title: "Event",
    taskListId: "errands",
    ...dates,
  });
  assert.equal(event.status, 201);
  assert.equal(event.body.data.taskListId, null);

  const { taskListId, ...legacyTask } = task.body.data;
  assert.equal(taskListId, "errands");
  const legacyUpdate = await call("POST", "sync", {
    cursor: 0,
    changes: [
      {
        kind: "event",
        id: "task",
        baseVersion: task.body.version,
        deleted: false,
        operationId: crypto.randomUUID(),
        data: { ...legacyTask, title: "Task edited" },
      },
    ],
  });
  assert.equal(legacyUpdate.status, 200);
  const legacyRecord = legacyUpdate.body.records.find(
    (record) => record.id === "task",
  );
  assert.equal(legacyRecord.data.taskListId, "errands");
  assert.equal(legacyRecord.data.title, "Task edited");

  const cleared = await call("PATCH", "events/task", {
    version: legacyRecord.version,
    taskListId: null,
  });
  assert.equal(cleared.status, 200);
  assert.equal(cleared.body.data.taskListId, null);
  const restored = await call("POST", "sync", {
    cursor: 0,
    changes: [
      {
        kind: "event",
        id: "task",
        baseVersion: cleared.body.version,
        deleted: false,
        operationId: crypto.randomUUID(),
        data: { ...cleared.body.data, taskListId: "errands" },
      },
    ],
  });
  assert.equal(restored.status, 200);
  assert.equal(
    restored.body.records.find((record) => record.id === "task").data
      .taskListId,
    "errands",
  );

  const legacyPull = await call("POST", "sync", { cursor: 0, changes: [] });
  assert.equal(legacyPull.status, 200);
  assert(!legacyPull.body.records.some((record) => record.kind === "taskList"));
  assert(
    legacyPull.body.records.some(
      (record) => record.kind === "event" && record.id === "task",
    ),
  );
  const capablePull = await call("POST", "sync", {
    cursor: 0,
    changes: [],
    capabilities: ["taskLists"],
  });
  assert.equal(capablePull.status, 200);
  assert.equal(
    capablePull.body.records.filter((record) => record.kind === "taskList")
      .length,
    2,
  );
  const pushed = await call("POST", "sync", {
    cursor: 0,
    capabilities: ["taskLists"],
    changes: [
      {
        kind: "taskList",
        id: "synced",
        baseVersion: 0,
        deleted: false,
        operationId: crypto.randomUUID(),
        data: { name: "Synced", sortOrder: 7 },
      },
    ],
  });
  assert.equal(pushed.status, 200);
  assert(
    pushed.body.records.some(
      (record) =>
        record.kind === "taskList" &&
        record.id === "synced" &&
        record.data.sortOrder === 7,
    ),
  );
});

test("deleting a task list clears taskListId on its tasks through REST and sync", async (t) => {
  const { call } = await harness(t);
  await call("POST", "calendars", { id: "personal", name: "Personal" });
  const restList = await call("POST", "task-lists", {
    id: "rest-list",
    name: "REST list",
  });
  const syncListPush = await call("POST", "sync", {
    cursor: 0,
    capabilities: ["taskLists"],
    changes: [
      {
        kind: "taskList",
        id: "sync-list",
        baseVersion: 0,
        deleted: false,
        operationId: crypto.randomUUID(),
        data: { name: "Sync list", sortOrder: 1 },
      },
    ],
  });
  assert.equal(syncListPush.status, 200);
  const syncList = syncListPush.body.records.find(
    (record) => record.kind === "taskList" && record.id === "sync-list",
  );
  const taskA = await call("POST", "events", {
    id: "task-a",
    calendarId: "personal",
    title: "A",
    kind: "TASK",
    taskListId: "rest-list",
    ...dates,
  });
  assert.equal(taskA.status, 201);
  const taskB = await call("POST", "events", {
    id: "task-b",
    calendarId: "personal",
    title: "B",
    kind: "TASK",
    taskListId: "sync-list",
    ...dates,
  });
  assert.equal(taskB.status, 201);
  const taskC = await call("POST", "events", {
    id: "task-c",
    calendarId: "personal",
    title: "C",
    kind: "TASK",
    taskListId: "sync-list",
    ...dates,
  });
  assert.equal(taskC.status, 201);

  const beforeDelete = await call("POST", "sync", {
    cursor: 0,
    changes: [],
    capabilities: ["taskLists"],
  });
  const deletedRest = await call("DELETE", "task-lists/rest-list", {
    version: restList.body.version,
  });
  assert.equal(deletedRest.status, 200);
  assert.equal(deletedRest.body.deleted, true);
  const afterA = await call("GET", "events/task-a");
  assert.equal(afterA.body.data.taskListId, null);
  assert(afterA.body.version > taskA.body.version);
  const restDelta = await call("POST", "sync", {
    cursor: beforeDelete.body.cursor,
    changes: [],
    capabilities: ["taskLists"],
  });
  assert(
    restDelta.body.records.some(
      (record) =>
        record.kind === "event" &&
        record.id === "task-a" &&
        record.data.taskListId === null,
    ),
  );

  const deletedSync = await call("POST", "sync", {
    cursor: beforeDelete.body.cursor,
    capabilities: ["taskLists"],
    changes: [
      {
        kind: "taskList",
        id: "sync-list",
        baseVersion: syncList.version,
        deleted: true,
        operationId: crypto.randomUUID(),
        data: null,
      },
    ],
  });
  assert.equal(deletedSync.status, 200);
  for (const id of ["task-b", "task-c"]) {
    const record = deletedSync.body.records.find(
      (entry) => entry.kind === "event" && entry.id === id,
    );
    assert(record, `${id} should be updated in the sync response`);
    assert.equal(record.data.taskListId, null);
    assert.equal(
      (await call("GET", `events/${id}`)).body.data.taskListId,
      null,
    );
  }
});
