using System.Windows;
using System.Windows.Controls;
using System.Windows.Input;
using Hopa.Windows.Integrations.Engine;

namespace Hopa.Windows.Ui.Board;

/// <summary>
/// The family board hub (W2.3, W2.4): the seven board pages and the parents' key page, laid out like
/// the settings hub. It draws <see cref="BoardViewModel"/> and forwards clicks; nothing is decided here.
/// </summary>
public partial class BoardWindow : Window
{
    private bool loading;

    public BoardWindow(IBoardEngine engine)
    {
        InitializeComponent();
        Model = new BoardViewModel(engine);
        DataContext = Model;
        foreach (var (key, label) in BoardViewModel.Pages)
        {
            PageNav.Items.Add(new ListBoxItem { Tag = key, Content = label });
        }

        PageNav.SelectedIndex = 0;
    }

    public BoardViewModel Model { get; }

    /// <summary>The board changed (another device, or this one): show the current page as it is now.</summary>
    public Task RefreshAsync() => Model.ReloadAsync();

    /// <summary>Shows one page; screenshots and tests call it directly.</summary>
    public async Task ShowPageAsync(string key)
    {
        loading = true;
        try
        {
            PageNav.SelectedIndex = BoardViewModel.Pages.Select(entry => entry.Key).ToList().IndexOf(key);
        }
        finally
        {
            loading = false;
        }

        await Model.LoadAsync(key);
    }

    private async void PageNav_SelectionChanged(object sender, SelectionChangedEventArgs e)
    {
        if (loading || PageNav.SelectedItem is not ListBoxItem { Tag: string key })
        {
            return;
        }

        await Model.LoadAsync(key);
    }

    private async void Add_Click(object sender, RoutedEventArgs e) => await AddAsync();

    private async void AddBox_KeyDown(object sender, KeyEventArgs e)
    {
        if (e.Key == Key.Enter)
        {
            await AddAsync();
        }
    }

    private async Task AddAsync()
    {
        if (await Model.AddAsync(AddBox.Text))
        {
            AddBox.Clear();
        }
    }

    private async void RowAction_Click(object sender, RoutedEventArgs e)
    {
        if (sender is not Button { DataContext: BoardAction action } button)
        {
            return;
        }

        // The row is the data context of the button's parent list.
        var row = FindRow(button);
        if (row != null)
        {
            await Model.ActAsync(row, action);
        }
    }

    private static BoardRow? FindRow(DependencyObject start)
    {
        DependencyObject? node = start;
        while (node != null)
        {
            if (node is FrameworkElement { DataContext: BoardRow row })
            {
                return row;
            }

            node = System.Windows.Media.VisualTreeHelper.GetParent(node);
        }

        return null;
    }

    private void Header_Drag(object sender, MouseButtonEventArgs e)
    {
        if (e.ButtonState == MouseButtonState.Pressed)
        {
            DragMove();
        }
    }

    private void Close_Click(object sender, RoutedEventArgs e) => Close();
}
