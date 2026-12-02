using System.Collections.Concurrent;
using System.Text.Json.Nodes;
using Hopa.Windows.Integrations.Engine;
using Hopa.Windows.Storage;
using Hopa.Windows.Ui.Board;
using Xunit;

namespace Hopa.Windows.IntegrationTests;

/// <summary>
/// The board families (family W2.1) over a real child process: pages, proposals, a refusal with
/// its code, the change event, toasts, and a private key kept across a restart.
/// </summary>
public sealed class EngineBoardTests
{
    private sealed class MemorySecrets : ISecretStore
    {
        public ConcurrentDictionary<string, string> Values { get; } = new();

        public string Read(string name) => Values.TryGetValue(name, out var value) ? value : "";

        public bool Write(string name, string secret)
        {
            Values[name] = secret;
            return true;
        }

        public bool Delete(string name) => Values.TryRemove(name, out _);
    }

    private static async Task<T> Within<T>(TaskCompletionSource<T> source) =>
        await source.Task.WaitAsync(TimeSpan.FromSeconds(10));

    [Fact]
    public async Task APageCarriesTheFrameAndTheRoster()
    {
        await using var host = FakeEngineProcess.Start();
        await using var client = new EngineHostClient(host.Transport);

        var page = await client.BoardStateAsync("myDay");

        Assert.Equal("myDay", page.Page);
        Assert.Equal("m-1", page.MemberId);
        Assert.Equal(new[] { "shared" }, page.Scopes);
        Assert.False(page.UpdateRequired);
        Assert.Equal(2, page.Members.Count);
        Assert.True(page.Members[0].HoldsPrivate);
        Assert.False(page.Members[1].HoldsPrivate);
    }

    [Fact]
    public async Task AProposalIsQueuedAndTheChangeEventArrives()
    {
        await using var host = FakeEngineProcess.Start();
        await using var client = new EngineHostClient(host.Transport);
        var changed = new TaskCompletionSource<long>(TaskCreationOptions.RunContinuationsAsynchronously);
        client.BoardChanged += (seqs, _) => changed.TrySetResult(seqs["shared"]);

        var op = new JsonObject { ["v"] = 1, ["kind"] = "create", ["item"] = new JsonObject { ["id"] = "item-1", ["type"] = "task", ["title"] = "T" } };
        var opId = await client.ProposeAsync("shared", op);

        Assert.Equal("op-1", opId);
        Assert.Equal(1, await Within(changed));
        var page = await client.BoardStateAsync("group");
        Assert.Single(page.Array("items"));
    }

    [Fact]
    public async Task AStaleChangeIsRefusedWithItsCode()
    {
        await using var host = FakeEngineProcess.Start();
        await using var client = new EngineHostClient(host.Transport);
        await client.ProposeAsync("shared", new JsonObject { ["v"] = 1, ["kind"] = "create", ["item"] = new JsonObject { ["id"] = "item-1", ["type"] = "task", ["title"] = "T" } });
        await client.ProposeAsync("shared", new JsonObject { ["v"] = 1, ["kind"] = "claim", ["itemId"] = "item-1", ["version"] = 1 });

        var refused = await Assert.ThrowsAsync<BoardRefusedException>(() =>
            client.ProposeAsync("shared", new JsonObject { ["v"] = 1, ["kind"] = "done", ["itemId"] = "item-1", ["version"] = 1 }));
        Assert.Equal("stale", refused.Code);

        var malformed = await Assert.ThrowsAsync<BoardRefusedException>(() =>
            client.ProposeAsync("kitchen", new JsonObject { ["kind"] = "create" }));
        Assert.Equal("E_SCHEMA", malformed.Code);
    }

    [Fact]
    public async Task ToastsAreShownAndAnAnswerCancelsByKey()
    {
        await using var host = FakeEngineProcess.Start();
        await using var client = new EngineHostClient(host.Transport);
        var shown = new TaskCompletionSource<BoardAlert>(TaskCreationOptions.RunContinuationsAsynchronously);
        var cancelled = new TaskCompletionSource<string>(TaskCreationOptions.RunContinuationsAsynchronously);
        client.AlertShown += alert => shown.TrySetResult(alert);
        client.AlertCancelled += key => cancelled.TrySetResult(key);

        await client.RequestAsync("board.alert-test", new JsonObject(), TimeSpan.FromSeconds(10));
        var alert = await Within(shown);
        Assert.Equal("item-1:2026-11-29.confirm:a1", alert.Key);
        Assert.True(alert.Urgent);
        Assert.Equal(new[] { "confirm", "done", "snooze" }, alert.Actions);

        Assert.Equal("op-alert", await client.AnswerAlertAsync(alert.Key, "confirm"));
        Assert.Equal(alert.Key, await Within(cancelled));
    }

    [Fact]
    public async Task TheBoardPagesWorkOverTheEngineProcess()
    {
        await using var host = FakeEngineProcess.Start();
        await using var client = new EngineHostClient(host.Transport);
        var model = new BoardViewModel(client);

        await model.LoadAsync("myDay");
        Assert.True(await model.AddAsync("Buy milk"));
        await model.LoadAsync("group");
        Assert.Equal(new[] { "Parent", "Child" }, model.Rows.Take(2).Select(row => row.Badge));
        Assert.Contains(model.Rows, row => row.Title == "Buy milk");

        await model.LoadAsync("keys");
        var peer = model.Rows.Single(row => row.Buttons.Count > 0);
        Assert.True(await model.ActAsync(peer, peer.Buttons[0]));
        Assert.Equal("This PC now holds the parents' key.", model.Status);
    }

    [Fact]
    public async Task APrivateKeyIsKeptAndLoadedAgainAfterARestart()
    {
        var secrets = new BoardSecrets(new MemorySecrets(), "test.board.private");

        await using (var first = FakeEngineProcess.Start())
        await using (var client = new EngineHostClient(first.Transport))
        {
            client.SecretPut += (scope, deviceId, epoch, key) =>
            {
                Assert.Equal("private", scope);
                Assert.Equal("pc-1", deviceId);
                secrets.Put(deviceId, epoch, key);
            };
            client.SendSecretsLoaded(secrets.LoadAll());
            var before = await client.BoardKeysAsync();
            Assert.Equal("verify_wrapper", before.State);
            var peer = Assert.Single(before.ToVerify);

            var after = await client.VerifyKeyAsync(peer.DeviceId, peer.Fingerprint);
            Assert.Equal("held", after.State);
            Assert.Equal(1, after.Epoch);
        }

        var kept = Assert.Single(secrets.LoadAll());
        Assert.Equal(("pc-1", 1), (kept.DeviceId, kept.Epoch));
        // A key kept for another device is sent too, and the engine ignores it.
        secrets.Put("pc-before", 2, "AgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgI=");

        await using var second = FakeEngineProcess.Start();
        await using var restarted = new EngineHostClient(second.Transport);
        restarted.SendSecretsLoaded(secrets.LoadAll());
        var status = await restarted.BoardKeysAsync();
        Assert.Equal("held", status.State);
        Assert.Equal(1, status.Epoch);
        Assert.Contains("private", (await restarted.BoardStateAsync("group")).Scopes);
    }
}
