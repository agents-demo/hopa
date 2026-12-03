using System.Text.Json.Nodes;
using Hopa.Windows.Integrations.Engine;
using Hopa.Windows.Storage;

namespace Hopa.Windows.Host;

/// <summary>
/// The engine host client of one host session. It owns construction, events and
/// shutdown; the window owns the UI reactions. The gateway socket now lives in
/// the engine, so there is no second socket here.
/// </summary>
public sealed class EngineSession : IAsyncDisposable
{
    public EngineSession()
    {
        Client = new EngineHostClient();
        Client.LogReceived += line => Log?.Invoke(line);
        Client.DeviceRequested += message => DeviceRequested?.Invoke(message);
        Client.BrowserRequested += message => BrowserRequested?.Invoke(message);
        Client.ApprovalRequested += message => ApprovalRequested?.Invoke(message);
        Client.SessionUpdated += message => SessionUpdated?.Invoke(message);
        Client.StepReceived += message => StepReceived?.Invoke(message);
        Client.SecretPut += OnSecretPut;
        Client.ChatChanged += (_, args) => ChatChanged?.Invoke(args.ConversationId);
    }

    public EngineHostClient Client { get; }

    public event Action<string>? Log;

    public event Action<JsonObject>? DeviceRequested;

    public event Action<JsonObject>? BrowserRequested;

    public event Action<JsonObject>? ApprovalRequested;

    public event Action<JsonObject>? SessionUpdated;

    public event Action<JsonObject>? StepReceived;

    /// <summary>The family board's private-scope keys in Credential Manager (WD3).</summary>
    public BoardSecrets BoardSecrets { get; } = new();

    /// <summary>
    /// Hands the sidecar the board keys this PC keeps, in memory only. Called after the window
    /// has subscribed to the board events.
    /// </summary>
    public void Start()
    {
        var unowned = BoardSecrets.ForgetUnowned();
        if (unowned > 0)
        {
            Log?.Invoke($"board: removed {unowned} kept key(s) that named no device");
        }

        Client.SendSecretsLoaded(BoardSecrets.LoadAll());
    }

    /// <summary>A new private-scope key from the sidecar: kept, never logged (only its epoch).</summary>
    private void OnSecretPut(string scope, string deviceId, int epoch, string key)
    {
        if (scope != "private")
        {
            return;
        }

        var kept = BoardSecrets.Put(deviceId, epoch, key);
        Log?.Invoke(kept
            ? $"board: kept the private key of epoch {epoch} in Credential Manager"
            : $"board: Credential Manager refused the private key of epoch {epoch}");
    }

    /// <summary>A conversation changed on the engine (a sync pass); only its id.</summary>
    public event Action<string>? ChatChanged;

    public async ValueTask DisposeAsync()
    {
        await Client.DisposeAsync();
    }
}
