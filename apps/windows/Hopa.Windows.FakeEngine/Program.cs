using System.Text.Json.Nodes;

// A minimal NDJSON host for the integration tests: one reply by id, then exit
// on shutdown. It is not the real sidecar; it only proves the wire.
var memory = new List<string>();
var skills = new List<(string Trigger, string Action)>();
var recipes = new List<(string Goal, string App)> { ("open mail", "mail") };
var profile = "everyday";
// The family board, as the sidecar answers it (W1.5): no reducer here, only the wire.
var boardItems = new List<(string Id, string Title, int Version)>();
var privateKeys = new Dictionary<int, string>();

string? line;
while ((line = Console.In.ReadLine()) != null)
{
    var message = JsonNode.Parse(line) as JsonObject;
    var type = message?["type"]?.GetValue<string>() ?? "";
    if (type == "shutdown")
    {
        break;
    }

    if (type == "secret.loaded")
    {
        // No reply: the keys stay in memory for this run, as in the sidecar.
        foreach (var key in (message?["privateKeys"] as JsonArray)?.OfType<JsonObject>() ?? Enumerable.Empty<JsonObject>())
        {
            // As the sidecar: only the keys of this device count.
            if (key["deviceId"]?.GetValue<string>() == "pc-1")
            {
                privateKeys[key["epoch"]?.GetValue<int>() ?? 0] = key["keyB64"]?.GetValue<string>() ?? "";
            }
        }

        continue;
    }

    var id = message?["id"]?.GetValue<string>() ?? "";
    var reply = new JsonObject
    {
        ["type"] = type,
        ["id"] = id,
    };

    switch (type)
    {
        case "memory.list":
            reply["ok"] = true;
            reply["items"] = Strings(memory);
            break;
        case "memory.add":
            var fact = message?["text"]?.GetValue<string>() ?? "";
            if (fact.Length == 0)
            {
                Error(reply, "E_SCHEMA", "text is empty");
            }
            else
            {
                if (!memory.Contains(fact))
                {
                    memory.Add(fact);
                }

                reply["type"] = "memory.list";
                reply["ok"] = true;
                reply["items"] = Strings(memory);
            }

            break;
        case "memory.delete":
            memory.Remove(message?["text"]?.GetValue<string>() ?? "");
            reply["type"] = "memory.list";
            reply["ok"] = true;
            reply["items"] = Strings(memory);
            break;
        case "memory.clear":
            memory.Clear();
            reply["type"] = "memory.list";
            reply["ok"] = true;
            reply["items"] = Strings(memory);
            break;
        case "skills.list":
            reply["ok"] = true;
            reply["items"] = SkillItems(skills);
            break;
        case "skills.add":
            var trigger = message?["trigger"]?.GetValue<string>() ?? "";
            var action = message?["action"]?.GetValue<string>() ?? "";
            if (trigger.Length == 0 || action.Length == 0)
            {
                Error(reply, "E_SCHEMA", "trigger and action are required");
            }
            else
            {
                skills.RemoveAll(skill => skill.Trigger == trigger);
                skills.Add((trigger, action));
                reply["type"] = "skills.list";
                reply["ok"] = true;
                reply["items"] = SkillItems(skills);
            }

            break;
        case "skills.delete":
            skills.RemoveAll(skill => skill.Trigger == (message?["trigger"]?.GetValue<string>() ?? ""));
            reply["type"] = "skills.list";
            reply["ok"] = true;
            reply["items"] = SkillItems(skills);
            break;
        case "skills.clear":
            skills.Clear();
            reply["type"] = "skills.list";
            reply["ok"] = true;
            reply["items"] = SkillItems(skills);
            break;
        case "history.list":
            reply["ok"] = true;
            reply["items"] = new JsonArray
            {
                new JsonObject
                {
                    ["conversationId"] = "c1",
                    ["title"] = "Say hello",
                    ["runId"] = "run-1",
                    ["createdAt"] = 123,
                    ["steps"] = 2,
                    ["executed"] = 1,
                    ["failed"] = 1,
                },
            };
            break;
        case "usage.summary":
            reply["ok"] = true;
            reply["total"] = 2;
            reply["executed"] = 1;
            reply["failed"] = 1;
            reply["payments"] = 0;
            reply["lastSevenDays"] = 2;
            reply["topActions"] = new JsonArray
            {
                new JsonObject { ["kind"] = "ui.tap", ["count"] = 1 },
                new JsonObject { ["kind"] = "ui.type", ["count"] = 1 },
            };
            break;
        case "recipes.list":
            reply["ok"] = true;
            reply["items"] = RecipeItems(recipes);
            break;
        case "recipes.delete":
            recipes.RemoveAll(recipe => recipe.Goal == (message?["goal"]?.GetValue<string>() ?? ""));
            reply["type"] = "recipes.list";
            reply["ok"] = true;
            reply["items"] = RecipeItems(recipes);
            break;
        case "recipes.clear":
            recipes.Clear();
            reply["type"] = "recipes.list";
            reply["ok"] = true;
            reply["items"] = RecipeItems(recipes);
            break;
        case "profiles.list":
            reply["ok"] = true;
            reply["selected"] = profile;
            reply["items"] = ProfileItems();
            break;
        case "profiles.select":
            var requested = message?["profile"]?.GetValue<string>() ?? "";
            if (!KnownProfiles().Any(entry => entry.Key == requested))
            {
                Error(reply, "E_SCHEMA", "unknown profile");
            }
            else
            {
                profile = requested;
                reply["type"] = "profiles.list";
                reply["ok"] = true;
                reply["selected"] = profile;
                reply["items"] = ProfileItems();
            }

            break;
        case "capabilities.summary":
            reply["ok"] = true;
            reply["platform"] = "windows";
            reply["profile"] = profile;
            reply["modelProvider"] = "openai";
            reply["modelName"] = "fake";
            reply["modelReady"] = false;
            reply["bridge"] = false;
            reply["gatewayPaired"] = false;
            reply["phoneOnline"] = false;
            reply["memory"] = memory.Count;
            reply["skills"] = skills.Count;
            reply["recipes"] = recipes.Count;
            reply["runs"] = 1;
            reply["windowsApps"] = 2;
            break;
        case "board.state":
            reply["ok"] = true;
            reply["page"] = message?["view"]?.GetValue<string>() ?? "group";
            reply["memberId"] = "m-1";
            reply["today"] = "2026-11-29";
            reply["timezone"] = "Asia/Jerusalem";
            reply["scopes"] = Strings(privateKeys.Count > 0 ? new[] { "shared", "private" } : new[] { "shared" });
            reply["updateRequired"] = false;
            reply["keptAside"] = new JsonArray();
            reply["pending"] = 0;
            reply["members"] = new JsonArray(
                new JsonObject { ["id"] = "m-1", ["name"] = "A", ["holdsPrivate"] = true, ["hasAccount"] = true, ["permissions"] = Strings(new[] { "board.private" }) },
                new JsonObject { ["id"] = "m-2", ["name"] = "B", ["holdsPrivate"] = false, ["hasAccount"] = true, ["permissions"] = new JsonArray() });
            var items = new JsonArray();
            foreach (var item in boardItems)
            {
                items.Add(new JsonObject { ["id"] = item.Id, ["title"] = item.Title, ["version"] = item.Version, ["scope"] = "shared", ["type"] = "task", ["status"] = "open" });
            }

            reply["items"] = items;
            break;
        case "board.propose":
            var op = message?["op"] as JsonObject;
            var scope = message?["scope"]?.GetValue<string>() ?? "";
            var kind = op?["kind"]?.GetValue<string>() ?? "";
            reply["type"] = "board.error";
            reply["request"] = type;
            if (op == null || (scope != "shared" && scope != "private"))
            {
                Error(reply, "E_SCHEMA", "board.propose needs a scope and an op");
            }
            else if (kind == "create")
            {
                var itemId = (op["item"] as JsonObject)?["id"]?.GetValue<string>() ?? $"item-{boardItems.Count + 1}";
                boardItems.Add((itemId, (op["item"] as JsonObject)?["title"]?.GetValue<string>() ?? "", 1));
                reply.Remove("request");
                reply["type"] = "board.proposed";
                reply["ok"] = true;
                reply["opId"] = $"op-{boardItems.Count}";
                Console.Out.WriteLine(new JsonObject
                {
                    ["type"] = "board.changed",
                    ["seqs"] = new JsonObject { ["shared"] = boardItems.Count },
                    ["updateRequired"] = false,
                }.ToJsonString());
            }
            else
            {
                var target = op["itemId"]?.GetValue<string>() ?? "";
                var version = op["version"]?.GetValue<int>() ?? 0;
                var found = boardItems.FindIndex(item => item.Id == target);
                if (found < 0)
                {
                    Error(reply, "not_found", "no such item");
                }
                else if (boardItems[found].Version != version)
                {
                    Error(reply, "stale", "the board refused the change");
                }
                else
                {
                    boardItems[found] = (boardItems[found].Id, boardItems[found].Title, version + 1);
                    reply.Remove("request");
                    reply["type"] = "board.proposed";
                    reply["ok"] = true;
                    reply["opId"] = $"op-{target}-{version + 1}";
                }
            }

            break;
        case "board.keys":
        case "board.verify":
            if (type == "board.verify" && message?["fingerprint"]?.GetValue<string>() == "fp-phone")
            {
                // The compared wrapper's key opens the wrap: the sidecar asks the window to keep it.
                privateKeys[1] = "AQIDBAUGBwgJCgsMDQ4PEBESExQVFhcYGRobHB0eHyA=";
                Console.Out.WriteLine(new JsonObject
                {
                    ["type"] = "secret.put",
                    ["scope"] = "private",
                    ["deviceId"] = "pc-1",
                    ["epoch"] = 1,
                    ["keyB64"] = privateKeys[1],
                }.ToJsonString());
            }

            reply["type"] = "board.keys";
            reply["ok"] = true;
            reply["state"] = privateKeys.Count > 0 ? "held" : "verify_wrapper";
            if (privateKeys.Count > 0)
            {
                reply["epoch"] = privateKeys.Keys.Max();
            }

            reply["ownFingerprint"] = "0000 1111 2222 3333 4444 5555 6666 7777";
            reply["toVerify"] = privateKeys.Count > 0
                ? new JsonArray()
                : new JsonArray(new JsonObject { ["deviceId"] = "phone-1", ["fingerprint"] = "fp-phone" });
            reply["unverifiedTargets"] = new JsonArray();
            break;
        case "board.members":
            reply["ok"] = true;
            reply["memberId"] = "m-1";
            reply["members"] = new JsonArray(
                new JsonObject { ["id"] = "m-1", ["name"] = "A", ["holdsPrivate"] = true, ["hasAccount"] = true });
            break;
        case "alert.answer":
        case "alert.snooze":
            var alertKey = message?["key"]?.GetValue<string>() ?? "";
            Console.Out.WriteLine(new JsonObject { ["type"] = "alert.cancel", ["key"] = alertKey }.ToJsonString());
            reply["type"] = "alert.answered";
            reply["ok"] = true;
            if (type == "alert.answer")
            {
                reply["opId"] = "op-alert";
            }

            break;
        case "board.alert-test":
            // A test hook of the fake only: emit one toast.
            Console.Out.WriteLine(new JsonObject
            {
                ["type"] = "alert.show",
                ["key"] = "item-1:2026-11-29.confirm:a1",
                ["title"] = "Pickup",
                ["body"] = "Are you on it?",
                ["itemId"] = "item-1",
                ["scope"] = "shared",
                ["urgent"] = true,
                ["actions"] = Strings(new[] { "confirm", "done", "snooze" }),
            }.ToJsonString());
            reply["ok"] = true;
            break;
        default:
            reply["answer"] = "hello";
            reply["conversationId"] = "c1";
            break;
    }

    Console.Out.WriteLine(reply.ToJsonString());
    Console.Out.Flush();
}

static JsonArray Strings(IEnumerable<string> values)
{
    var array = new JsonArray();
    foreach (var value in values)
    {
        array.Add(value);
    }

    return array;
}

static JsonArray SkillItems(IEnumerable<(string Trigger, string Action)> values)
{
    var array = new JsonArray();
    foreach (var (trigger, action) in values)
    {
        array.Add(new JsonObject { ["trigger"] = trigger, ["action"] = action });
    }

    return array;
}

static JsonArray RecipeItems(IEnumerable<(string Goal, string App)> values)
{
    var array = new JsonArray();
    foreach (var (goal, app) in values)
    {
        array.Add(new JsonObject
        {
            ["goal"] = goal,
            ["app"] = app,
            ["steps"] = 2,
            ["at"] = 123,
            ["replayable"] = true,
            ["screenHash"] = "sha256:before",
            ["endHash"] = "sha256:after",
        });
    }

    return array;
}

static JsonArray ProfileItems()
{
    var array = new JsonArray();
    foreach (var (key, label) in KnownProfiles())
    {
        array.Add(new JsonObject { ["key"] = key, ["label"] = label });
    }

    return array;
}

static (string Key, string Label)[] KnownProfiles() => new[]
{
    ("everyday", "Everyday"),
    ("easy", "Easy"),
    ("kid", "Kid"),
    ("power", "Power"),
    ("social", "Social"),
};

static void Error(JsonObject reply, string code, string message)
{
    reply["ok"] = false;
    reply["code"] = code;
    reply["error"] = message;
}
