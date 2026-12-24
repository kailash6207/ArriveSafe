const string = { type: "STRING" };
const integer = { type: "INTEGER" };
const boolean = { type: "BOOLEAN" };

const tools = {
  set_destination: ["Set the trip destination.", { query: string }, ["query"]],
  set_contact: ["Set an arrival contact by name or phone number.", { name_or_number: string, slot: integer }, ["name_or_number"]],
  set_radius: ["Set the arrival radius and optionally enable already-inside alerts.", {
    meters: integer, notify_if_already_inside: boolean,
  }, ["meters"]],
  start_monitoring: ["Ask the user to confirm starting trip monitoring.", {}, []],
  stop_monitoring: ["Stop trip monitoring.", {}, []],
  get_trip_status: ["Read trip status, approximate distance and GPS accuracy.", {}, []],
  save_current_place: ["Save a named destination bookmark.", { name: string }, ["name"]],
  send_test_sms: ["Ask the user to confirm sending a test SMS.", {}, []],
};

export function setupFrame(model) {
  const functionDeclarations = Object.entries(tools).map(([name, [description, properties, required]]) => ({
    name,
    description,
    parameters: { type: "OBJECT", properties, ...(required.length && { required }) },
  }));
  return {
    setup: {
      model,
      generationConfig: {
        responseModalities: ["AUDIO"],
        speechConfig: { voiceConfig: { prebuiltVoiceConfig: { voiceName: "Aoede" } } },
      },
      systemInstruction: { parts: [{ text: "You are ArriveSafe's concise voice assistant. Use tools for trip actions. Tell the user when an action requires confirmation." }] },
      tools: [{ functionDeclarations }],
      inputAudioTranscription: {},
      outputAudioTranscription: {},
    },
  };
}

const text = (value, max) => typeof value === "string" && value.length > 0 && value.length <= max;
const object = (value) => value !== null && typeof value === "object" && !Array.isArray(value);
const allowedKeys = (value, keys) => object(value) && Object.keys(value).every((key) => keys.includes(key));
const toolId = (value) => text(value, 160);

export function validateToolCall(call) {
  if (!object(call) || !Object.hasOwn(tools, call.name) || !toolId(call.id)) return false;
  const [, properties, required] = tools[call.name];
  const args = call.args ?? {};
  if (!allowedKeys(args, Object.keys(properties)) || !required.every((key) => Object.hasOwn(args, key))) return false;
  return Object.entries(args).every(([key, value]) => {
    switch (key) {
      case "slot": return value === 1 || value === 2;
      case "meters": return Number.isInteger(value) && value >= 50 && value <= 10_000;
      case "notify_if_already_inside": return typeof value === "boolean";
      default: return text(value, 512);
    }
  });
}

const toolResultKeys = [
  "status", "error", "message", "destination_name", "active_radius_meters", "distance_meters",
  "slot", "contact_name", "radius_meters", "notify_if_already_inside", "is_monitoring_active",
  "destination", "gps_accuracy_meters", "background_location_ok", "battery_unrestricted", "saved_name",
];

export function validateClientFrame(frame, pendingCalls) {
  if (!object(frame) || Object.keys(frame).length !== 1) return false;
  if (Object.hasOwn(frame, "realtimeInput")) {
    const input = frame.realtimeInput;
    const audio = input?.audio;
    return allowedKeys(input, ["audio"]) && allowedKeys(audio, ["mimeType", "data"]) &&
      audio.mimeType === "audio/pcm;rate=16000" && text(audio.data, 4096) &&
      audio.data.length % 4 === 0 && /^[A-Za-z0-9+/]+={0,2}$/.test(audio.data);
  }
  if (Object.hasOwn(frame, "clientContent")) {
    const content = frame.clientContent;
    const turn = content?.turns?.[0];
    const part = turn?.parts?.[0];
    return allowedKeys(content, ["turns", "turnComplete"]) && content.turnComplete === true &&
      Array.isArray(content.turns) && content.turns.length === 1 &&
      allowedKeys(turn, ["role", "parts"]) && turn.role === "user" &&
      Array.isArray(turn.parts) && turn.parts.length === 1 && allowedKeys(part, ["text"]) && text(part.text, 4096);
  }
  if (!Object.hasOwn(frame, "toolResponse")) return false;
  const responses = frame.toolResponse?.functionResponses;
  if (!allowedKeys(frame.toolResponse, ["functionResponses"]) ||
      !Array.isArray(responses) || responses.length < 1 || responses.length > 8) return false;
  const ids = new Set();
  for (const item of responses) {
    if (!allowedKeys(item, ["id", "name", "response"]) || !toolId(item.id) ||
        pendingCalls.get(item.id) !== item.name || ids.has(item.id) ||
        !allowedKeys(item.response, ["result"]) || !allowedKeys(item.response.result, toolResultKeys) ||
        !Object.values(item.response.result).every((value) =>
          text(value, 1024) || typeof value === "boolean" || Number.isSafeInteger(value))) return false;
    ids.add(item.id);
  }
  for (const id of ids) pendingCalls.delete(id);
  return true;
}
