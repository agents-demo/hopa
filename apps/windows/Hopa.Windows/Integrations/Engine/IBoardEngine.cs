using System.Text.Json.Nodes;

namespace Hopa.Windows.Integrations.Engine;

/// <summary>What the board pages need from the sidecar; <see cref="EngineHostClient"/> in the app.</summary>
public interface IBoardEngine
{
    Task<BoardPage> BoardStateAsync(string view, string? from = null);

    Task<string> ProposeAsync(string scope, JsonObject op);

    Task<BoardKeyStatus> BoardKeysAsync();

    Task<BoardKeyStatus> VerifyKeyAsync(string? deviceId, string fingerprint);
}
