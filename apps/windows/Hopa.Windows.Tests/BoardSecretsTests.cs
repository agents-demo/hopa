using Hopa.Windows.Storage;
using Xunit;

namespace Hopa.Windows.Tests;

public sealed class BoardSecretsTests
{
    private sealed class MemorySecrets : ISecretStore
    {
        public Dictionary<string, string> Values { get; } = new();

        public bool Refuse { get; set; }

        public string Read(string name) => Values.TryGetValue(name, out var value) ? value : "";

        public bool Write(string name, string secret)
        {
            if (Refuse)
            {
                return false;
            }

            Values[name] = secret;
            return true;
        }

        public bool Delete(string name) => Values.Remove(name);
    }

    [Fact]
    public void KeysAreKeptPerDeviceAndEpoch()
    {
        var store = new MemorySecrets();
        var secrets = new BoardSecrets(store, "t");

        Assert.True(secrets.Put("dev-b", 1, "b-one"));
        Assert.True(secrets.Put("dev-a", 2, "a-two"));
        Assert.True(secrets.Put("dev-a", 1, "a-one"));
        Assert.True(secrets.Put("dev-a", 2, "a-two"));

        Assert.Equal(
            new[] { new BoardKey("dev-a", 1, "a-one"), new BoardKey("dev-a", 2, "a-two"), new BoardKey("dev-b", 1, "b-one") },
            secrets.LoadAll());
        Assert.Equal("a-one", store.Values["t.dev-a.1"]);
        Assert.Equal("b-one", store.Values["t.dev-b.1"]);
    }

    [Fact]
    public void AnIndexedKeyWithoutItsEntryOrABadIndexEntryIsSkipped()
    {
        var store = new MemorySecrets();
        store.Values["t.index"] = "dev-a:1,dev-a:x,nodevice,dev-a:3,bad.id:4";
        store.Values["t.dev-a.3"] = "a-three";

        Assert.Equal(new[] { new BoardKey("dev-a", 3, "a-three") }, new BoardSecrets(store, "t").LoadAll());
    }

    [Fact]
    public void ARefusedWriteABadEpochOrABadDeviceIsReported()
    {
        var store = new MemorySecrets { Refuse = true };
        var secrets = new BoardSecrets(store, "t");
        Assert.False(secrets.Put("dev-a", 1, "key"));
        store.Refuse = false;
        Assert.False(secrets.Put("dev-a", 0, "key"));
        Assert.False(secrets.Put("dev-a", 1, ""));
        Assert.False(secrets.Put("", 1, "key"));
        Assert.False(secrets.Put("dev.a", 1, "key"));
        Assert.Empty(secrets.LoadAll());
    }

    [Fact]
    public void KeysThatNameNoDeviceAreRemoved()
    {
        var store = new MemorySecrets();
        store.Values["t.epochs"] = "1,2";
        store.Values["t.1"] = "old-one";
        store.Values["t.2"] = "old-two";
        var secrets = new BoardSecrets(store, "t");
        secrets.Put("dev-a", 1, "a-one");

        Assert.Equal(2, secrets.ForgetUnowned());

        Assert.False(store.Values.ContainsKey("t.epochs"));
        Assert.False(store.Values.ContainsKey("t.1"));
        Assert.Equal(new[] { new BoardKey("dev-a", 1, "a-one") }, secrets.LoadAll());
        Assert.Equal(0, secrets.ForgetUnowned());
    }

    [Fact]
    public void ClearForgetsEveryKey()
    {
        var store = new MemorySecrets();
        var secrets = new BoardSecrets(store, "t");
        secrets.Put("dev-a", 1, "a");
        secrets.Put("dev-b", 2, "b");

        secrets.Clear();

        Assert.Empty(store.Values);
        Assert.Empty(secrets.LoadAll());
    }
}
