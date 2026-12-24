import assert from "node:assert/strict";
import test from "node:test";
import { setupFrame, validateClientFrame, validateToolCall } from "./live-protocol.mjs";

test("a client can send voice and text but cannot change the model or provider setup", () => {
  const pending = new Map();
  assert.equal(validateClientFrame(setupFrame("models/test-only"), pending), false);
  assert.equal(validateClientFrame({ realtimeInput: { audio: { mimeType: "audio/pcm;rate=16000", data: "AAAA" } } }, pending), true);
  assert.equal(validateClientFrame({ realtimeInput: { audio: { mimeType: "image/jpeg", data: "AAAA" } } }, pending), false);
  const text = { clientContent: { turns: [{ role: "user", parts: [{ text: "Hello" }] }], turnComplete: true } };
  assert.equal(validateClientFrame(text, pending), true);
  text.clientContent.turns[0].role = "model";
  assert.equal(validateClientFrame(text, pending), false);
});

test("tool calls enforce names, argument types and bounds", () => {
  assert.equal(validateToolCall({ name: "set_radius", id: "radius", args: { meters: 150 } }), true);
  assert.equal(validateToolCall({ name: "set_radius", id: "radius", args: { meters: 10001 } }), false);
  assert.equal(validateToolCall({ name: "set_radius", id: "radius", args: { meters: 150, extra: true } }), false);
  assert.equal(validateToolCall({ name: "unknown_tool", id: "unknown" }), false);
});

test("tool responses cannot include raw phone numbers or coordinates, or replay a call ID", () => {
  const pending = new Map([["call-id", "set_contact"]]);
  const result = { status: "ok", phone: "5550100" };
  const response = { toolResponse: { functionResponses: [{ id: "call-id", name: "set_contact", response: { result } }] } };
  assert.equal(validateClientFrame(response, pending), false);
  delete result.phone;
  result.latitude = 10;
  assert.equal(validateClientFrame(response, pending), false);
  delete result.latitude;
  result.slot = 1;
  assert.equal(validateClientFrame(response, pending), true);
  assert.equal(validateClientFrame(response, pending), false);
});
