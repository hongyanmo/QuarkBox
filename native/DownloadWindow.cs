using System;
using System.IO;
using System.Threading;
using System.Threading.Tasks;
using System.Windows;
using System.Windows.Controls;
using System.Windows.Media;

namespace QuarkBoxNative
{
    /// <summary>
    /// Progress window for a single original-quality cloud-to-local download.
    /// Keeps .part files on cancellation so the next attempt resumes.
    /// </summary>
    public sealed class DownloadWindow : Window
    {
        private readonly MediaItem _item;
        private readonly MediaFile _file;
        private readonly string _targetPath;
        private readonly AppStore _store;
        private readonly QuarkClient _quark;
        private readonly Netdisk115Client _net115;
        private readonly BaiduClient _baidu;

        private CancellationTokenSource _cts;
        private DownloadService.DownloadSource _source;
        private bool _finished;
        private long _lastBytes;
        private DateTime _lastTick;

        private readonly TextBlock _titleTb;
        private readonly TextBlock _statusTb;
        private readonly TextBlock _detailTb;
        private readonly TextBlock _pathTb;
        private readonly Border _barFill;
        private readonly Button _actionBtn;
        private const double BarWidth = 452;

        public event Action<string> Completed;
        public event Action<string> Failed;

        public DownloadWindow(
            Window owner,
            MediaItem item,
            MediaFile file,
            string targetPath,
            AppStore store,
            QuarkClient quark,
            Netdisk115Client net115,
            BaiduClient baidu)
        {
            _item = item;
            _file = file;
            _targetPath = targetPath;
            _store = store;
            _quark = quark;
            _net115 = net115;
            _baidu = baidu;

            Title = "下载到本地";
            Width = 520;
            Height = 252;
            ResizeMode = ResizeMode.NoResize;
            WindowStartupLocation = WindowStartupLocation.CenterOwner;
            Owner = owner;
            Background = CinemaTheme.BgBrush;
            Foreground = CinemaTheme.TextBrush;
            FontFamily = CinemaTheme.UiFont;
            CinemaTheme.ApplyDarkTitleBar(this);

            string displayTitle = _item != null ? (_item.DisplayTitle ?? _item.Title ?? "影片") : "影片";
            if (_item != null && _item.Kind == "tv" && _file != null && _file.Episode.HasValue)
                displayTitle += " - 第 " + _file.Episode.Value + " 集";

            var root = new StackPanel { Margin = new Thickness(34, 22, 34, 20) };

            var head = new StackPanel { Orientation = Orientation.Horizontal, Margin = new Thickness(0, 0, 0, 12) };
            head.Children.Add(new TextBlock
            {
                Text = "下载到本地",
                FontSize = 16,
                FontWeight = FontWeights.SemiBold,
                Foreground = CinemaTheme.TextBrush
            });
            head.Children.Add(new Border
            {
                BorderBrush = CinemaTheme.AccentBorderBrush,
                BorderThickness = new Thickness(1),
                CornerRadius = new CornerRadius(11),
                Background = CinemaTheme.AccentSoftBrush,
                Padding = new Thickness(9, 2, 9, 2),
                Margin = new Thickness(10, 0, 0, 0),
                Child = new TextBlock { Text = "原画直链", FontSize = 11, Foreground = CinemaTheme.Accent2Brush }
            });
            root.Children.Add(head);

            _titleTb = new TextBlock
            {
                Text = displayTitle,
                FontSize = 14,
                FontWeight = FontWeights.Medium,
                Foreground = CinemaTheme.TextBrush,
                TextTrimming = TextTrimming.CharacterEllipsis,
                Margin = new Thickness(0, 0, 0, 10)
            };
            root.Children.Add(_titleTb);

            _statusTb = new TextBlock
            {
                Text = "正在解析原画直链…",
                FontSize = 12.5,
                Foreground = CinemaTheme.MutedBrush,
                Margin = new Thickness(0, 0, 0, 8)
            };
            root.Children.Add(_statusTb);

            var barBg = new Border
            {
                Width = BarWidth,
                Height = 6,
                CornerRadius = new CornerRadius(3),
                Background = CinemaTheme.Surface2Brush,
                HorizontalAlignment = HorizontalAlignment.Left,
                Margin = new Thickness(0, 0, 0, 10)
            };
            _barFill = new Border
            {
                Width = 0,
                Height = 6,
                CornerRadius = new CornerRadius(3),
                Background = CinemaTheme.AccentBrush,
                HorizontalAlignment = HorizontalAlignment.Left
            };
            barBg.Child = _barFill;
            root.Children.Add(barBg);

            _detailTb = new TextBlock
            {
                Text = "等待开始…",
                FontSize = 12,
                Foreground = CinemaTheme.MutedBrush,
                Margin = new Thickness(0, 0, 0, 6)
            };
            root.Children.Add(_detailTb);

            _pathTb = new TextBlock
            {
                Text = _targetPath,
                FontSize = 11,
                Foreground = CinemaTheme.Muted2Brush,
                TextTrimming = TextTrimming.CharacterEllipsis,
                Margin = new Thickness(0, 0, 0, 14)
            };
            root.Children.Add(_pathTb);

            _actionBtn = CinemaTheme.CreateGlassButton("取消并保留断点", "close", 36, 12.5);
            _actionBtn.HorizontalAlignment = HorizontalAlignment.Right;
            _actionBtn.Click += delegate
            {
                if (_finished) Close();
                else
                {
                    _statusTb.Text = "正在取消…";
                    if (_cts != null) _cts.Cancel();
                }
            };
            root.Children.Add(_actionBtn);

            Content = root;
            Closing += delegate { if (!_finished && _cts != null) _cts.Cancel(); };
        }

        public async Task StartAsync()
        {
            _cts = new CancellationTokenSource();
            _lastTick = DateTime.UtcNow;
            var progress = new Progress<DownloadService.DownloadProgress>(OnProgress);
            string error = null;
            bool canceled = false;

            try
            {
                _source = await DownloadService.PrepareAsync(
                    _store, _quark, _net115, _baidu, _item, _file, _cts.Token).ConfigureAwait(true);
                _statusTb.Text = "正在下载原画文件…";
                await DownloadService.DownloadAsync(_source, _targetPath, progress, _cts.Token).ConfigureAwait(true);
                _finished = true;
                if (Completed != null) Completed(_targetPath);
                Close();
            }
            catch (OperationCanceledException)
            {
                canceled = true;
                _statusTb.Text = "已取消，已下载部分已保留，可重新下载续传";
                _detailTb.Text = "断点文件：" + Path.GetFileName(_targetPath) + ".part";
                CinemaTheme.SetButtonLabel(_actionBtn, "关闭");
            }
            catch (Exception ex)
            {
                error = ex.Message;
                _statusTb.Text = "下载失败：" + error;
                CinemaTheme.SetButtonLabel(_actionBtn, "关闭");
            }
            finally
            {
                if (_source != null && !string.IsNullOrEmpty(_source.ProxyUrl))
                {
                    try { LocalStreamProxy.Instance.UnregisterStream(_source.ProxyUrl); } catch { }
                }
                if (!_finished)
                {
                    _finished = true;
                    if (canceled && Failed != null) Failed(""); // empty = canceled, no error toast
                    else if (error != null && Failed != null) Failed(error);
                }
            }
        }

        private void OnProgress(DownloadService.DownloadProgress p)
        {
            if (_finished) return;
            double ratio = p.Total > 0 ? Math.Max(0, Math.Min(1, (double)p.Downloaded / p.Total)) : 0;
            _barFill.Width = BarWidth * ratio;

            var now = DateTime.UtcNow;
            double dt = (now - _lastTick).TotalSeconds;
            double speed = dt >= 0.4 ? Math.Max(0, (p.Downloaded - _lastBytes) / dt) : 0;
            if (dt >= 0.4)
            {
                _lastBytes = p.Downloaded;
                _lastTick = now;
            }

            string pct = (ratio * 100).ToString("F1") + "%";
            string speedText = DownloadService.FormatSpeed(speed);
            string etaText = ratio < 0.999 ? DownloadService.FormatEta(p.Total - p.Downloaded, speed) : "即将完成";
            _detailTb.Text = DownloadService.FormatBytes(p.Downloaded) + " / " +
                             DownloadService.FormatBytes(p.Total) + " (" + pct + ") · " +
                             speedText + " · 剩余 " + etaText;
            if (!string.IsNullOrEmpty(p.Stage)) _statusTb.Text = p.Stage;
        }
    }
}
