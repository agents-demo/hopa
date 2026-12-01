using System.Text.Json.Nodes;
using System.Windows;
using Hopa.Windows.Ui.Dialogs;

namespace Hopa.Windows.Ui.Shell;

/// <summary>Hand a goal to a household device; the sidecar seals it.</summary>
public partial class MainWindow
{
    private async void SendTask_Click(object sender, RoutedEventArgs e)
    {
        if (client == null)
        {
            // Never a silent click: an unpaired window says why it cannot send.
            StatusText.Text = "Pair this PC with the backend first.";
            return;
        }

        List<JsonObject> devices;
        try
        {
            devices = await client.DevicesAsync();
        }
        catch (Exception error)
        {
            StatusText.Text = error.Message;
            return;
        }

        var targets = devices.Count(device =>
            device["revokedAt"] == null && device["current"]?.GetValue<bool>() != true);
        if (targets == 0)
        {
            StatusText.Text = "No other device is in your household yet.";
            return;
        }

        var dialog = new SendTaskWindow(client, devices) { Owner = this };
        if (dialog.ShowDialog() == true)
        {
            StatusText.Text = $"Sent to {dialog.SentTo}";
            Log($"task.send sent to {dialog.SentTo}");
        }
    }
}
