using System.Text.Json.Nodes;

namespace Hopa.Windows.Integrations.Engine;

/// <summary>
/// One board page as the sidecar computed it (family W1.5). The window draws it and decides
/// nothing; <see cref="Raw"/> keeps the page's own part (items, occurrences, lists...). Board
/// content: shown on this screen, never logged.
/// </summary>
public sealed record BoardPage(
    string Page,
    string MemberId,
    string Today,
    string Timezone,
    IReadOnlyList<string> Scopes,
    bool UpdateRequired,
    int Pending,
    IReadOnlyList<BoardMember> Members,
    JsonObject Raw)
{
    public bool HoldsPrivateScope => Scopes.Contains("private");

    public IEnumerable<JsonObject> Array(string key) =>
        Raw[key] is JsonArray array ? array.OfType<JsonObject>() : Enumerable.Empty<JsonObject>();
}

/// <summary>A member as the board lists them: whether they hold <c>board.private</c>, never a role.</summary>
public sealed record BoardMember(string Id, string Name, bool HoldsPrivate, bool HasAccount);

/// <summary>The private key's state on this PC. Fingerprints are public; no key material.</summary>
public sealed record BoardKeyStatus(
    string State,
    int? Epoch,
    string OwnFingerprint,
    IReadOnlyList<BoardPeer> ToVerify,
    IReadOnlyList<string> UnverifiedTargets,
    int? LostEpoch);

/// <summary>A wrapper key the PC was offered: the person compares its fingerprint on both screens.</summary>
public sealed record BoardPeer(string? DeviceId, string Fingerprint);

/// <summary>One toast to show, tagged by <see cref="Key"/>. Title and body are never logged.</summary>
public sealed record BoardAlert(
    string Key,
    string Title,
    string Body,
    string ItemId,
    string Scope,
    bool Urgent,
    IReadOnlyList<string> Actions);

/// <summary>
/// The sidecar refused a board request. Screens read <see cref="Code"/> (`stale`, `forbidden`,
/// `not_ready`, `E_SCOPE`...), never the message.
/// </summary>
public sealed class BoardRefusedException : InvalidOperationException
{
    public BoardRefusedException(string code, string message)
        : base(message)
    {
        Code = code;
    }

    public string Code { get; }
}
