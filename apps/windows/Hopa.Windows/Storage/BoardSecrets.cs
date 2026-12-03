namespace Hopa.Windows.Storage;

/// <summary>Named secrets; Windows Credential Manager in the app, a dictionary in tests.</summary>
public interface ISecretStore
{
    string Read(string name);

    bool Write(string name, string secret);

    bool Delete(string name);
}

/// <summary>The app's <see cref="ISecretStore"/>: Credential Manager, per user.</summary>
public sealed class CredentialSecretStore : ISecretStore
{
    public string Read(string name) => CredentialStore.Read(name);

    public bool Write(string name, string secret) => CredentialStore.Write(name, secret);

    public bool Delete(string name) => CredentialStore.Delete(name);
}

/// <summary>One kept private-scope key: the device it was issued to, its epoch, the key (base64).</summary>
public sealed record BoardKey(string DeviceId, int Epoch, string KeyB64);

/// <summary>
/// The family board's private-scope keys on this PC (WD3): one Credential Manager entry per device
/// and key epoch (<c>hopa.board.private.&lt;deviceId&gt;.&lt;epoch&gt;</c>), plus an index of them.
/// A key belongs to the device it was issued to: a PC admitted again (another group, a new device
/// id) must not reuse an older admission's key, so the sidecar gets every kept key with its device
/// id and uses only its own. Nothing here logs a key.
/// </summary>
public sealed class BoardSecrets
{
    public const string Prefix = "hopa.board.private";
    private readonly ISecretStore store;
    private readonly string prefix;

    public BoardSecrets(ISecretStore? store = null, string prefix = Prefix)
    {
        this.store = store ?? new CredentialSecretStore();
        this.prefix = prefix;
    }

    private string IndexName => $"{prefix}.index";

    private string KeyName(string deviceId, int epoch) => $"{prefix}.{deviceId}.{epoch}";

    /// <summary>Keeps the key of <paramref name="epoch"/> for <paramref name="deviceId"/>. False when it could not be kept.</summary>
    public bool Put(string deviceId, int epoch, string keyB64)
    {
        if (epoch < 1 || keyB64.Length == 0 || !ValidDevice(deviceId))
        {
            return false;
        }

        if (!store.Write(KeyName(deviceId, epoch), keyB64))
        {
            return false;
        }

        var entries = Entries();
        if (!entries.Contains((deviceId, epoch)))
        {
            entries.Add((deviceId, epoch));
        }

        return store.Write(IndexName, string.Join(",", entries.Select(entry => $"{entry.DeviceId}:{entry.Epoch}")));
    }

    /// <summary>Every kept key, by device then epoch; an indexed key without its entry is skipped.</summary>
    public IReadOnlyList<BoardKey> LoadAll() =>
        Entries()
            .OrderBy(entry => entry.DeviceId, StringComparer.Ordinal)
            .ThenBy(entry => entry.Epoch)
            .Select(entry => new BoardKey(entry.DeviceId, entry.Epoch, store.Read(KeyName(entry.DeviceId, entry.Epoch))))
            .Where(kept => kept.KeyB64.Length > 0)
            .ToList();

    /// <summary>
    /// Deletes keys kept in the first format (<c>&lt;prefix&gt;.&lt;epoch&gt;</c>, no device): nothing says
    /// which admission they belong to, so they cannot be used safely. Returns how many were removed.
    /// </summary>
    public int ForgetUnowned()
    {
        var legacyIndex = $"{prefix}.epochs";
        var epochs = store.Read(legacyIndex)
            .Split(',', StringSplitOptions.RemoveEmptyEntries | StringSplitOptions.TrimEntries)
            .Select(text => int.TryParse(text, out var epoch) ? epoch : 0)
            .Where(epoch => epoch > 0)
            .ToList();
        foreach (var epoch in epochs)
        {
            store.Delete($"{prefix}.{epoch}");
        }

        store.Delete(legacyIndex);
        return epochs.Count;
    }

    /// <summary>Forgets every key.</summary>
    public void Clear()
    {
        foreach (var (deviceId, epoch) in Entries())
        {
            store.Delete(KeyName(deviceId, epoch));
        }

        store.Delete(IndexName);
    }

    private List<(string DeviceId, int Epoch)> Entries() =>
        store.Read(IndexName)
            .Split(',', StringSplitOptions.RemoveEmptyEntries | StringSplitOptions.TrimEntries)
            .Select(text => text.Split(':', 2))
            .Where(parts => parts.Length == 2 && ValidDevice(parts[0]) && int.TryParse(parts[1], out var epoch) && epoch > 0)
            .Select(parts => (parts[0], int.Parse(parts[1])))
            .Distinct()
            .ToList();

    /// <summary>A device id is a server id: letters, digits and dashes, no separator characters.</summary>
    private static bool ValidDevice(string deviceId) =>
        deviceId.Length is > 0 and <= 64 && deviceId.All(c => char.IsAsciiLetterOrDigit(c) || c == '-');
}
