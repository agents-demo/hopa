using System.Text.Json.Nodes;

namespace Hopa.Windows.Integrations.Engine;

/// <summary>
/// The family board families (W1.5): pages, proposals, the roster, the private key, and the
/// board's events. The sidecar decides (WD1); this class only carries requests and replies.
/// </summary>
public sealed partial class EngineHostClient : IBoardEngine
{
    private static readonly TimeSpan BoardWait = TimeSpan.FromSeconds(20);

    /// <summary>The board changed: pages ask again. Arguments: the seq per scope, update required.</summary>
    public event Action<IReadOnlyDictionary<string, long>, bool>? BoardChanged;

    /// <summary>An own proposal will never be on the board: its op id and the stable code.</summary>
    public event Action<string, string>? BoardDropped;

    /// <summary>
    /// The sidecar asks the window to keep a private-scope key (WD3): scope, the device it was issued
    /// to, epoch, base64 key.
    /// </summary>
    public event Action<string, string, int, string>? SecretPut;

    public async Task<BoardPage> BoardStateAsync(string view, string? from = null)
    {
        var fields = new JsonObject { ["view"] = view };
        if (from != null)
        {
            fields["from"] = from;
        }

        var response = Board(await RequestAsync("board.state", fields, BoardWait));
        return new BoardPage(
            Text(response, "page"),
            Text(response, "memberId"),
            Text(response, "today"),
            Text(response, "timezone"),
            Strings(response["scopes"]),
            response["updateRequired"]?.GetValue<bool>() == true,
            response["pending"]?.GetValue<int>() ?? 0,
            Members(response["members"]),
            response);
    }

    /// <summary>Proposes one change; returns the op id. Throws <see cref="BoardRefusedException"/> with the code.</summary>
    public async Task<string> ProposeAsync(string scope, JsonObject op)
    {
        var response = Board(await RequestAsync(
            "board.propose",
            new JsonObject { ["scope"] = scope, ["op"] = op.DeepClone() },
            BoardWait));
        return Text(response, "opId");
    }

    public async Task<(string? MemberId, IReadOnlyList<BoardMember> Members)> BoardMembersAsync()
    {
        var response = Board(await RequestAsync("board.members", new JsonObject(), BoardWait));
        return (response["memberId"]?.GetValue<string>(), Members(response["members"]));
    }

    public async Task<BoardKeyStatus> BoardKeysAsync() =>
        Keys(Board(await RequestAsync("board.keys", new JsonObject(), BoardWait)));

    /// <summary>The person compared this fingerprint on both screens (D16).</summary>
    public async Task<BoardKeyStatus> VerifyKeyAsync(string? deviceId, string fingerprint)
    {
        var fields = new JsonObject { ["fingerprint"] = fingerprint };
        if (!string.IsNullOrEmpty(deviceId))
        {
            fields["deviceId"] = deviceId;
        }

        return Keys(Board(await RequestAsync("board.verify", fields, BoardWait)));
    }

    /// <summary>
    /// At start, the private keys the window keeps (WD3), possibly none, each with its device. The
    /// sidecar uses only those of its own device. No reply.
    /// </summary>
    public void SendSecretsLoaded(IEnumerable<Storage.BoardKey> keys)
    {
        var array = new JsonArray();
        foreach (var key in keys)
        {
            array.Add(new JsonObject { ["deviceId"] = key.DeviceId, ["epoch"] = key.Epoch, ["keyB64"] = key.KeyB64 });
        }

        Send(new JsonObject { ["type"] = "secret.loaded", ["privateKeys"] = array });
    }

    private void OnBoardEvent(JsonObject message, string type)
    {
        switch (type)
        {
            case "board.changed":
                var seqs = new Dictionary<string, long>();
                if (message["seqs"] is JsonObject map)
                {
                    foreach (var pair in map)
                    {
                        seqs[pair.Key] = pair.Value?.GetValue<long>() ?? 0;
                    }
                }

                BoardChanged?.Invoke(seqs, message["updateRequired"]?.GetValue<bool>() == true);
                break;
            case "board.dropped":
                BoardDropped?.Invoke(Text(message, "opId"), Text(message, "code"));
                break;
            case "secret.put":
                SecretPut?.Invoke(
                    Text(message, "scope"),
                    Text(message, "deviceId"),
                    message["epoch"]?.GetValue<int>() ?? 0,
                    Text(message, "keyB64"));
                break;
            case "alert.show":
                AlertShown?.Invoke(new BoardAlert(
                    Text(message, "key"),
                    Text(message, "title"),
                    Text(message, "body"),
                    Text(message, "itemId"),
                    Text(message, "scope"),
                    message["urgent"]?.GetValue<bool>() == true,
                    Strings(message["actions"])));
                break;
            case "alert.cancel":
                AlertCancelled?.Invoke(Text(message, "key"));
                break;
        }
    }

    /// <summary>A board reply, or <see cref="BoardRefusedException"/> for a `board.error`.</summary>
    private static JsonObject Board(JsonObject response)
    {
        if (response["ok"]?.GetValue<bool>() == false)
        {
            throw new BoardRefusedException(
                response["code"]?.GetValue<string>() ?? "E_INTERNAL",
                response["error"]?.GetValue<string>() ?? "the board refused the request");
        }

        return response;
    }

    private static BoardKeyStatus Keys(JsonObject response)
    {
        var peers = new List<BoardPeer>();
        if (response["toVerify"] is JsonArray array)
        {
            foreach (var peer in array.OfType<JsonObject>())
            {
                peers.Add(new BoardPeer(peer["deviceId"]?.GetValue<string>(), Text(peer, "fingerprint")));
            }
        }

        return new BoardKeyStatus(
            Text(response, "state"),
            response["epoch"]?.GetValue<int>(),
            Text(response, "ownFingerprint"),
            peers,
            Strings(response["unverifiedTargets"]),
            response["lostEpoch"]?.GetValue<int>());
    }

    private static IReadOnlyList<BoardMember> Members(JsonNode? node)
    {
        var members = new List<BoardMember>();
        if (node is JsonArray array)
        {
            foreach (var member in array.OfType<JsonObject>())
            {
                members.Add(new BoardMember(
                    Text(member, "id"),
                    Text(member, "name"),
                    member["holdsPrivate"]?.GetValue<bool>() == true,
                    member["hasAccount"]?.GetValue<bool>() == true));
            }
        }

        return members;
    }

    private static IReadOnlyList<string> Strings(JsonNode? node) =>
        node is JsonArray array
            ? array.Select(value => value?.GetValue<string>() ?? "").Where(value => value.Length > 0).ToList()
            : new List<string>();

    private static string Text(JsonObject message, string key) => message[key]?.GetValue<string>() ?? "";
}
