using System.Text.Json.Nodes;
using System.Windows;
using Hopa.Windows.Integrations.Engine;

namespace Hopa.Windows.Ui.Dialogs;

/// <summary>
/// One dialog for the other direction: pick a household device, type a goal,
/// and the sidecar seals and sends it. The sidecar's reply is a client task id
/// or a stable code; the phone's answer arrives on the gateway, not here.
/// </summary>
public partial class SendTaskWindow : Window
{
    private readonly EngineHostClient client;

    public SendTaskWindow(EngineHostClient client, IEnumerable<JsonObject> devices)
    {
        this.client = client;
        InitializeComponent();
        foreach (var device in devices)
        {
            // This PC and a revoked device are not targets.
            if (device["revokedAt"] != null || device["current"]?.GetValue<bool>() == true)
            {
                continue;
            }

            var id = device["id"]?.GetValue<string>();
            if (string.IsNullOrWhiteSpace(id))
            {
                continue;
            }

            Devices.Items.Add(new DeviceChoice(
                id,
                device["name"]?.GetValue<string>() is { Length: > 0 } name ? name : id));
        }

        if (Devices.Items.Count > 0)
        {
            Devices.SelectedIndex = 0;
        }

        GoalBox.Focus();
    }

    /// <summary>The device name the last send went to, for the window's status line.</summary>
    public string SentTo { get; private set; } = "";

    /// <summary>
    /// Null when the sidecar accepted the task; otherwise the stable code to
    /// show, so a refused send never reads as success.
    /// </summary>
    internal static string? RefusalCode(JsonObject reply) =>
        reply["ok"]?.GetValue<bool>() == true ? null : reply["code"]?.GetValue<string>() ?? "E_AGENT";

    private async void Send_Click(object sender, RoutedEventArgs e)
    {
        if (Devices.SelectedItem is not DeviceChoice choice)
        {
            Status.Text = "Choose a device.";
            return;
        }

        var goal = GoalBox.Text.Trim();
        if (goal.Length == 0)
        {
            Status.Text = "Type what it should do.";
            return;
        }

        SendButton.IsEnabled = false;
        Status.Text = "Sending...";
        try
        {
            var reply = await client.SendTaskAsync(choice.Id, goal);
            if (RefusalCode(reply) is { } code)
            {
                Status.Text = code;
                return;
            }

            SentTo = choice.Name;
            DialogResult = true;
        }
        catch (Exception error)
        {
            Status.Text = error.Message;
        }
        finally
        {
            SendButton.IsEnabled = true;
        }
    }

    private sealed record DeviceChoice(string Id, string Name)
    {
        public override string ToString() => Name;
    }
}
