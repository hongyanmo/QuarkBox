using System;
using System.Collections.Generic;
using System.Globalization;
using System.IO;
using System.Linq;
using System.Threading;
using System.Threading.Tasks;
using System.Windows;
using System.Windows.Controls;
using System.Windows.Input;
using System.Windows.Media;
using System.Windows.Media.Animation;
using System.Windows.Media.Effects;
using System.Windows.Shapes;
using System.Windows.Threading;
using Microsoft.Win32;

namespace QuarkBoxNative
{
    /// <summary>
    /// Borderless transparent WPF overlay floating directly over the Win32 libmpv surface.
    /// Avoids WPF HwndHost airspace limitations while providing 60fps frosted glass controls.
    /// </summary>
    public class PlayerOverlayWindow : Window
    {
        private readonly AppStore _store;
        private readonly QuarkClient _quark;
        private readonly Netdisk115Client _net115;
        private readonly MpvVideoHost _mpv;
        private readonly Action _onCloseRequested;
        private readonly Action _onToggleFullscreen;
        private readonly Func<bool> _isFullscreen;

        private MediaItem _item;
        private MediaFile _file;
        private PlayStreamInfo _streamInfo;
        private VideoVariant _currentVariant;
        private List<SubtitleTrack> _cloudSubs = new List<SubtitleTrack>();
        private string _activeExternalSubPath = "";
        private string _activeCloudSubFid = "";
        private bool _subEnabled = true;
        private double _subScale = 1.0;
        private double _subDelay = 0.0;
        private double _speed = 1.0;
        private double _volume = 100.0;
        private bool _muted = false;
        private bool _reattachSubPending = false;
        private int _loadGeneration = 0;

        // UI elements
        private readonly Grid _root;
        private readonly Border _topBar;
        private readonly TranslateTransform _topBarTx;
        private readonly Grid _bottomArea;
        private readonly Border _bottomBar;
        private readonly TranslateTransform _bottomBarTx;
        private readonly TextBlock _titleText;
        private readonly TextBlock _epText;
        private readonly TextBlock _resBadge;
        private readonly TextBlock _clockText;
        private readonly Button _epToggleBtn;
        private readonly Border _toastPill;
        private readonly TranslateTransform _toastTx;
        private readonly TextBlock _toastText;
        private readonly Border _loadingOverlay;
        private readonly TextBlock _loadingText;
        private readonly Border _errorOverlay;
        private readonly TextBlock _errorText;

        // Center / side micro-interaction badges
        private readonly Border _centerBadge;
        private readonly ScaleTransform _centerBadgeScale;
        private readonly StackPanel _centerBadgeContent;
        private readonly Border _volHud;
        private readonly Border _volHudFill;
        private readonly TextBlock _volHudText;
        private readonly DispatcherTimer _volHudTimer;

        private readonly Grid _seekHitArea;
        private readonly Border _seekTrack;
        private readonly Border _seekBuffered;
        private readonly Border _seekPlayed;
        private readonly Ellipse _seekKnob;
        private readonly Border _seekTooltip;
        private readonly TextBlock _seekTooltipText;

        private readonly Button _playBtn;
        private readonly Button _prevBtn;
        private readonly Button _nextBtn;
        private readonly Button _muteBtn;
        private readonly Slider _volSlider;
        private readonly TextBlock _timeText;
        private readonly TextBlock _remainText;
        private readonly Button _speedBtn;
        private readonly Button _audioBtn;
        private readonly Button _subBtn;
        private readonly Button _qualityBtn;
        private readonly Button _fsBtn;

        private readonly Border _popupBackdrop;
        private readonly Border _popupContainer;
        private readonly TranslateTransform _popupTx;
        private readonly ScaleTransform _popupScale;
        private readonly StackPanel _popupContent;
        private readonly Border _episodeDrawer;
        private readonly TranslateTransform _drawerTx;
        private readonly StackPanel _seasonBar;
        private readonly WrapPanel _episodeGrid;

        private readonly CubicEase _easeOut = new CubicEase { EasingMode = EasingMode.EaseOut };
        private readonly CubicEase _easeIn = new CubicEase { EasingMode = EasingMode.EaseIn };

        private readonly DispatcherTimer _pollTimer;
        private readonly DispatcherTimer _hideTimer;
        private readonly DispatcherTimer _toastTimer;

        private bool _isDraggingSeek;
        private double _dragSeekTime;
        private double _lastDuration;
        private double _lastTimePos;
        private long _lastProgressSaveMs;
        private string _openPopup = ""; // quality | sub | speed | audio
        private bool _episodeDrawerOpen;
        private int _activeSeason = 1;
        private bool _uiVisible = true;
        private DateTime _lastClickAt = DateTime.MinValue;
        private bool _eofHandled;

        public PlayerOverlayWindow(
            Window owner,
            AppStore store,
            QuarkClient quark,
            MpvVideoHost mpv,
            Action onCloseRequested,
            Action onToggleFullscreen,
            Func<bool> isFullscreen,
            Netdisk115Client net115 = null)
        {
            Owner = owner;
            _store = store;
            _quark = quark;
            _net115 = net115;
            _mpv = mpv;
            _onCloseRequested = onCloseRequested;
            _onToggleFullscreen = onToggleFullscreen;
            _isFullscreen = isFullscreen;

            WindowStyle = WindowStyle.None;
            AllowsTransparency = true;
            Background = Brushes.Transparent;
            ShowInTaskbar = false;
            ResizeMode = ResizeMode.NoResize;
            AllowDrop = true;
            FontFamily = CinemaTheme.UiFont;

            _volume = _store.GetPrefDouble("volume", 100.0);
            _speed = _store.GetPrefDouble("speed", 1.0);
            _subScale = _store.GetPrefDouble("subScale", 1.0);

            // Root with 1/255 alpha catches mouse movement, clicks, wheel, and drag-drop everywhere over the video!
            _root = new Grid
            {
                Background = new SolidColorBrush(Color.FromArgb(1, 0, 0, 0)),
                ClipToBounds = true
            };
            Content = _root;

            /* ---------------- TOP BAR ---------------- */
            _topBarTx = new TranslateTransform(0, 0);
            _topBar = new Border
            {
                VerticalAlignment = VerticalAlignment.Top,
                Padding = new Thickness(26, 20, 26, 44),
                RenderTransform = _topBarTx,
                Background = new LinearGradientBrush(
                    Color.FromArgb(220, 6, 7, 11),
                    Color.FromArgb(0, 6, 7, 11),
                    90)
            };
            var topGrid = new Grid();
            topGrid.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
            topGrid.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });
            topGrid.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });

            var backBtn = CinemaTheme.CreateGlassButton("返回", "back", 36, 13);
            backBtn.ToolTip = "返回片库 (Esc)";
            backBtn.Click += delegate { ClosePlayer(); };
            Grid.SetColumn(backBtn, 0);
            topGrid.Children.Add(backBtn);

            var titleStack = new StackPanel
            {
                Orientation = Orientation.Horizontal,
                VerticalAlignment = VerticalAlignment.Center,
                Margin = new Thickness(14, 0, 16, 0)
            };
            _titleText = new TextBlock
            {
                FontSize = 17.5,
                FontWeight = FontWeights.Bold,
                Foreground = CinemaTheme.TextBrush,
                TextTrimming = TextTrimming.CharacterEllipsis,
                MaxWidth = 560,
                VerticalAlignment = VerticalAlignment.Center
            };
            _epText = new TextBlock
            {
                FontSize = 14,
                Foreground = CinemaTheme.Accent2Brush,
                Margin = new Thickness(10, 1, 0, 0),
                VerticalAlignment = VerticalAlignment.Center
            };
            titleStack.Children.Add(_titleText);
            titleStack.Children.Add(_epText);
            Grid.SetColumn(titleStack, 1);
            topGrid.Children.Add(titleStack);

            var topRight = new StackPanel { Orientation = Orientation.Horizontal, VerticalAlignment = VerticalAlignment.Center };

            var resBadgeBorder = new Border
            {
                CornerRadius = new CornerRadius(999),
                Background = new SolidColorBrush(Color.FromArgb(175, 14, 17, 27)),
                BorderBrush = CinemaTheme.AccentBorderBrush,
                BorderThickness = new Thickness(1),
                Padding = new Thickness(11, 5, 11, 5),
                Margin = new Thickness(0, 0, 10, 0),
                VerticalAlignment = VerticalAlignment.Center
            };
            _resBadge = new TextBlock
            {
                FontSize = 11.5,
                FontWeight = FontWeights.Bold,
                Foreground = CinemaTheme.Accent2Brush,
                Text = "准备中"
            };
            resBadgeBorder.Child = _resBadge;
            topRight.Children.Add(resBadgeBorder);

            // Subtle cinema wall clock
            var clockBorder = new Border
            {
                CornerRadius = new CornerRadius(999),
                Background = new SolidColorBrush(Color.FromArgb(145, 14, 17, 27)),
                BorderBrush = CinemaTheme.LineBrush,
                BorderThickness = new Thickness(1),
                Padding = new Thickness(10, 5, 10, 5),
                Margin = new Thickness(0, 0, 10, 0),
                VerticalAlignment = VerticalAlignment.Center
            };
            _clockText = new TextBlock
            {
                FontSize = 12,
                FontWeight = FontWeights.SemiBold,
                Foreground = CinemaTheme.MutedBrush,
                Text = DateTime.Now.ToString("HH:mm")
            };
            clockBorder.Child = _clockText;
            topRight.Children.Add(clockBorder);

            _epToggleBtn = CinemaTheme.CreateGlassButton("选集", "list", 34, 13);
            _epToggleBtn.Visibility = Visibility.Collapsed;
            _epToggleBtn.Click += delegate { ToggleEpisodeDrawer(); };
            topRight.Children.Add(_epToggleBtn);

            Grid.SetColumn(topRight, 2);
            topGrid.Children.Add(topRight);
            _topBar.Child = topGrid;
            _root.Children.Add(_topBar);

            /* ---------------- LOADING & ERROR OVERLAYS ---------------- */
            _loadingOverlay = new Border
            {
                HorizontalAlignment = HorizontalAlignment.Center,
                VerticalAlignment = VerticalAlignment.Center,
                CornerRadius = new CornerRadius(20),
                Background = new SolidColorBrush(Color.FromArgb(228, 13, 16, 26)),
                BorderBrush = CinemaTheme.AccentBorderBrush,
                BorderThickness = new Thickness(1),
                Padding = new Thickness(24, 16, 26, 16),
                Visibility = Visibility.Collapsed,
                Effect = new DropShadowEffect { Color = Colors.Black, BlurRadius = 28, ShadowDepth = 6, Opacity = 0.65 }
            };
            var loadStack = new StackPanel { Orientation = Orientation.Horizontal, VerticalAlignment = VerticalAlignment.Center };
            // 3 pulsing amber wave dots
            var dotsWrap = new StackPanel { Orientation = Orientation.Horizontal, VerticalAlignment = VerticalAlignment.Center, Margin = new Thickness(0, 0, 14, 0) };
            for (int di = 0; di < 3; di++)
            {
                var dot = new Ellipse
                {
                    Width = 8,
                    Height = 8,
                    Fill = CinemaTheme.AccentBrush,
                    Margin = new Thickness(di == 0 ? 0 : 5, 0, 0, 0),
                    Opacity = 0.35
                };
                var pulse = new DoubleAnimation(0.25, 1.0, TimeSpan.FromMilliseconds(520))
                {
                    AutoReverse = true,
                    RepeatBehavior = RepeatBehavior.Forever,
                    BeginTime = TimeSpan.FromMilliseconds(di * 160),
                    EasingFunction = new SineEase { EasingMode = EasingMode.EaseInOut }
                };
                dot.BeginAnimation(UIElement.OpacityProperty, pulse);
                dotsWrap.Children.Add(dot);
            }
            _loadingText = new TextBlock { Text = "正在缓冲视频流…", FontSize = 14, Foreground = CinemaTheme.TextBrush, FontWeight = FontWeights.SemiBold };
            loadStack.Children.Add(dotsWrap);
            loadStack.Children.Add(_loadingText);
            _loadingOverlay.Child = loadStack;
            _root.Children.Add(_loadingOverlay);

            /* ---------------- CENTER INTERACTION FEEDBACK BADGE ---------------- */
            _centerBadgeScale = new ScaleTransform(0.85, 0.85);
            _centerBadge = new Border
            {
                HorizontalAlignment = HorizontalAlignment.Center,
                VerticalAlignment = VerticalAlignment.Center,
                MinWidth = 86,
                Height = 86,
                CornerRadius = new CornerRadius(43),
                Background = new SolidColorBrush(Color.FromArgb(205, 13, 16, 26)),
                BorderBrush = CinemaTheme.AccentBorderBrush,
                BorderThickness = new Thickness(1.2),
                Padding = new Thickness(20, 0, 20, 0),
                Opacity = 0,
                IsHitTestVisible = false,
                RenderTransformOrigin = new Point(0.5, 0.5),
                RenderTransform = _centerBadgeScale,
                Effect = new DropShadowEffect { Color = Colors.Black, BlurRadius = 26, ShadowDepth = 4, Opacity = 0.6 }
            };
            _centerBadgeContent = new StackPanel
            {
                Orientation = Orientation.Horizontal,
                HorizontalAlignment = HorizontalAlignment.Center,
                VerticalAlignment = VerticalAlignment.Center
            };
            _centerBadge.Child = _centerBadgeContent;
            _root.Children.Add(_centerBadge);

            /* ---------------- TOP-CENTER VOLUME HUD CAPSULE ---------------- */
            _volHud = new Border
            {
                HorizontalAlignment = HorizontalAlignment.Center,
                VerticalAlignment = VerticalAlignment.Top,
                Margin = new Thickness(0, 76, 0, 0),
                CornerRadius = new CornerRadius(999),
                Background = new SolidColorBrush(Color.FromArgb(225, 13, 16, 26)),
                BorderBrush = CinemaTheme.LineStrongBrush,
                BorderThickness = new Thickness(1),
                Padding = new Thickness(16, 9, 16, 9),
                Opacity = 0,
                IsHitTestVisible = false,
                Effect = new DropShadowEffect { Color = Colors.Black, BlurRadius = 18, ShadowDepth = 4, Opacity = 0.5 }
            };
            var volHudRow = new StackPanel { Orientation = Orientation.Horizontal, VerticalAlignment = VerticalAlignment.Center };
            var volHudIcon = CinemaTheme.MakeIcon("volume", 16, CinemaTheme.AccentBrush);
            volHudIcon.Margin = new Thickness(0, 0, 10, 0);
            volHudRow.Children.Add(volHudIcon);
            var volHudTrack = new Border
            {
                Width = 110,
                Height = 5,
                CornerRadius = new CornerRadius(2.5),
                Background = new SolidColorBrush(Color.FromArgb(55, 255, 255, 255)),
                VerticalAlignment = VerticalAlignment.Center
            };
            _volHudFill = new Border
            {
                HorizontalAlignment = HorizontalAlignment.Left,
                Width = 110,
                Height = 5,
                CornerRadius = new CornerRadius(2.5),
                Background = CinemaTheme.AccentBrush
            };
            volHudTrack.Child = _volHudFill;
            volHudRow.Children.Add(volHudTrack);
            _volHudText = new TextBlock
            {
                Text = "100%",
                FontSize = 12,
                FontWeight = FontWeights.Bold,
                Foreground = CinemaTheme.TextBrush,
                Margin = new Thickness(10, 0, 0, 0),
                MinWidth = 36
            };
            volHudRow.Children.Add(_volHudText);
            _volHud.Child = volHudRow;
            _root.Children.Add(_volHud);

            _errorOverlay = new Border
            {
                HorizontalAlignment = HorizontalAlignment.Center,
                VerticalAlignment = VerticalAlignment.Center,
                CornerRadius = new CornerRadius(18),
                Background = new SolidColorBrush(Color.FromArgb(240, 16, 19, 30)),
                BorderBrush = CinemaTheme.LineStrongBrush,
                BorderThickness = new Thickness(1),
                Padding = new Thickness(28, 24, 28, 24),
                MaxWidth = 440,
                Visibility = Visibility.Collapsed
            };
            var errStack = new StackPanel { HorizontalAlignment = HorizontalAlignment.Center };
            errStack.Children.Add(new TextBlock
            {
                Text = "播放遇到问题",
                FontSize = 17,
                FontWeight = FontWeights.Bold,
                Foreground = CinemaTheme.TextBrush,
                HorizontalAlignment = HorizontalAlignment.Center,
                Margin = new Thickness(0, 0, 0, 8)
            });
            _errorText = new TextBlock
            {
                Text = "",
                FontSize = 13.5,
                Foreground = CinemaTheme.MutedBrush,
                TextWrapping = TextWrapping.Wrap,
                TextAlignment = TextAlignment.Center,
                Margin = new Thickness(0, 0, 0, 18)
            };
            errStack.Children.Add(_errorText);
            var errBtns = new StackPanel { Orientation = Orientation.Horizontal, HorizontalAlignment = HorizontalAlignment.Center };
            var retryBtn = CinemaTheme.CreateIvoryButton("重新加载", "refresh", 38, 13.5);
            retryBtn.Click += delegate { ReloadCurrentAsync(true); };
            errBtns.Children.Add(retryBtn);
            var switchResBtn = CinemaTheme.CreateGlassButton("切换清晰度", null, 38, 13.5);
            switchResBtn.Margin = new Thickness(10, 0, 0, 0);
            switchResBtn.Click += delegate
            {
                _errorOverlay.Visibility = Visibility.Collapsed;
                OpenPopup("quality");
            };
            errBtns.Children.Add(switchResBtn);
            errStack.Children.Add(errBtns);
            _errorOverlay.Child = errStack;
            _root.Children.Add(_errorOverlay);

            /* ---------------- CORNER STATUS TOAST ---------------- */
            _toastTx = new TranslateTransform(0, 10);
            _toastPill = new Border
            {
                HorizontalAlignment = HorizontalAlignment.Left,
                VerticalAlignment = VerticalAlignment.Bottom,
                Margin = new Thickness(34, 0, 0, 134),
                CornerRadius = new CornerRadius(999),
                Background = new SolidColorBrush(Color.FromArgb(232, 14, 17, 27)),
                BorderBrush = CinemaTheme.AccentBorderBrush,
                BorderThickness = new Thickness(1),
                Padding = new Thickness(15, 8, 15, 8),
                Opacity = 0,
                RenderTransform = _toastTx,
                IsHitTestVisible = false,
                Effect = new DropShadowEffect { Color = Colors.Black, BlurRadius = 18, ShadowDepth = 4, Opacity = 0.5 }
            };
            _toastText = new TextBlock { FontSize = 13, FontWeight = FontWeights.SemiBold, Foreground = CinemaTheme.Accent2Brush };
            _toastPill.Child = _toastText;
            _root.Children.Add(_toastPill);

            /* ---------------- SIGNATURE FLOATING CINEMA GLASS DOCK ---------------- */
            _bottomBarTx = new TranslateTransform(0, 0);
            _bottomArea = new Grid
            {
                VerticalAlignment = VerticalAlignment.Bottom,
                RenderTransform = _bottomBarTx
            };
            // Soft bottom cinema vignette behind the floating capsule dock
            _bottomArea.Children.Add(new Border
            {
                Height = 165,
                VerticalAlignment = VerticalAlignment.Bottom,
                IsHitTestVisible = false,
                Background = new LinearGradientBrush(
                    Color.FromArgb(0, 6, 7, 11),
                    Color.FromArgb(210, 6, 7, 11),
                    90)
            });

            _bottomBar = new Border
            {
                VerticalAlignment = VerticalAlignment.Bottom,
                Margin = new Thickness(26, 0, 26, 20),
                CornerRadius = new CornerRadius(20),
                Padding = new Thickness(22, 12, 22, 14),
                Background = new SolidColorBrush(Color.FromArgb(218, 13, 16, 26)),
                BorderBrush = new SolidColorBrush(Color.FromArgb(46, 255, 255, 255)),
                BorderThickness = new Thickness(1),
                Effect = new DropShadowEffect { Color = Colors.Black, BlurRadius = 32, ShadowDepth = 8, Opacity = 0.68 }
            };
            var botStack = new StackPanel();

            // Elastic Glowing Amber Timeline with hover tooltip
            _seekHitArea = new Grid { Height = 26, Background = Brushes.Transparent, Cursor = Cursors.Hand };
            _seekTrack = new Border
            {
                Height = 4,
                CornerRadius = new CornerRadius(3),
                Background = new SolidColorBrush(Color.FromArgb(58, 255, 255, 255)),
                VerticalAlignment = VerticalAlignment.Center
            };
            _seekBuffered = new Border
            {
                Height = 4,
                Width = 0,
                CornerRadius = new CornerRadius(3),
                Background = new SolidColorBrush(Color.FromArgb(105, 255, 255, 255)),
                HorizontalAlignment = HorizontalAlignment.Left,
                VerticalAlignment = VerticalAlignment.Center
            };
            _seekPlayed = new Border
            {
                Height = 4,
                Width = 0,
                CornerRadius = new CornerRadius(3),
                Background = new LinearGradientBrush(Color.FromRgb(229, 154, 36), Color.FromRgb(255, 213, 128), 0),
                HorizontalAlignment = HorizontalAlignment.Left,
                VerticalAlignment = VerticalAlignment.Center
            };
            _seekKnob = new Ellipse
            {
                Width = 14,
                Height = 14,
                Fill = CinemaTheme.Accent2Brush,
                Stroke = CinemaTheme.DarkTextBrush,
                StrokeThickness = 1.5,
                HorizontalAlignment = HorizontalAlignment.Left,
                VerticalAlignment = VerticalAlignment.Center,
                Opacity = 0,
                Effect = new DropShadowEffect { Color = Color.FromRgb(245, 181, 71), BlurRadius = 10, ShadowDepth = 0, Opacity = 0.85 }
            };
            _seekTooltip = new Border
            {
                CornerRadius = new CornerRadius(8),
                Background = new SolidColorBrush(Color.FromArgb(240, 14, 17, 27)),
                BorderBrush = CinemaTheme.AccentBorderBrush,
                BorderThickness = new Thickness(1),
                Padding = new Thickness(9, 4, 9, 4),
                HorizontalAlignment = HorizontalAlignment.Left,
                VerticalAlignment = VerticalAlignment.Top,
                Margin = new Thickness(0, -32, 0, 0),
                Visibility = Visibility.Collapsed,
                IsHitTestVisible = false
            };
            _seekTooltipText = new TextBlock { FontSize = 11.5, FontWeight = FontWeights.Bold, Foreground = CinemaTheme.Accent2Brush };
            _seekTooltip.Child = _seekTooltipText;

            _seekHitArea.Children.Add(_seekTrack);
            _seekHitArea.Children.Add(_seekBuffered);
            _seekHitArea.Children.Add(_seekPlayed);
            _seekHitArea.Children.Add(_seekKnob);
            _seekHitArea.Children.Add(_seekTooltip);

            _seekHitArea.MouseEnter += delegate
            {
                var expand = new DoubleAnimation(7, TimeSpan.FromMilliseconds(160)) { EasingFunction = _easeOut };
                _seekTrack.BeginAnimation(FrameworkElement.HeightProperty, expand);
                _seekBuffered.BeginAnimation(FrameworkElement.HeightProperty, expand);
                _seekPlayed.BeginAnimation(FrameworkElement.HeightProperty, expand);
                _seekKnob.BeginAnimation(UIElement.OpacityProperty, new DoubleAnimation(1.0, TimeSpan.FromMilliseconds(150)));
            };
            _seekHitArea.MouseLeave += delegate
            {
                if (!_isDraggingSeek)
                {
                    var shrink = new DoubleAnimation(4, TimeSpan.FromMilliseconds(180)) { EasingFunction = _easeOut };
                    _seekTrack.BeginAnimation(FrameworkElement.HeightProperty, shrink);
                    _seekBuffered.BeginAnimation(FrameworkElement.HeightProperty, shrink);
                    _seekPlayed.BeginAnimation(FrameworkElement.HeightProperty, shrink);
                    _seekKnob.BeginAnimation(UIElement.OpacityProperty, new DoubleAnimation(0.0, TimeSpan.FromMilliseconds(160)));
                    _seekTooltip.Visibility = Visibility.Collapsed;
                }
            };
            _seekHitArea.MouseLeftButtonDown += OnSeekMouseDown;
            _seekHitArea.MouseMove += OnSeekMouseMove;
            _seekHitArea.MouseLeftButtonUp += OnSeekMouseUp;

            botStack.Children.Add(_seekHitArea);

            // Controls row
            var ctrlGrid = new Grid { Margin = new Thickness(0, 6, 0, 0) };
            ctrlGrid.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });
            ctrlGrid.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });

            var leftCtrl = new StackPanel { Orientation = Orientation.Horizontal, VerticalAlignment = VerticalAlignment.Center };
            _playBtn = CinemaTheme.CreateIconButton("pause", 42, 22);
            _playBtn.ToolTip = "播放 / 暂停 (空格)";
            _playBtn.Click += delegate { TogglePlayPauseWithFeedback(); };
            leftCtrl.Children.Add(_playBtn);

            var rw10Btn = MakeCompactSeekBtn("-10s", -10);
            var ff10Btn = MakeCompactSeekBtn("+10s", 10);
            leftCtrl.Children.Add(rw10Btn);
            leftCtrl.Children.Add(ff10Btn);

            _prevBtn = CinemaTheme.CreateIconButton("skipPrev", 36, 18);
            _prevBtn.ToolTip = "上一集";
            _prevBtn.Visibility = Visibility.Collapsed;
            _prevBtn.Click += delegate { PlayAdjacentEpisode(-1); };
            leftCtrl.Children.Add(_prevBtn);

            _nextBtn = CinemaTheme.CreateIconButton("skipNext", 36, 18);
            _nextBtn.ToolTip = "下一集";
            _nextBtn.Visibility = Visibility.Collapsed;
            _nextBtn.Click += delegate { PlayAdjacentEpisode(1); };
            leftCtrl.Children.Add(_nextBtn);

            _muteBtn = CinemaTheme.CreateIconButton("volume", 36, 18);
            _muteBtn.Margin = new Thickness(6, 0, 0, 0);
            _muteBtn.ToolTip = "静音 (M)";
            _muteBtn.Click += delegate
            {
                _muted = !_muted;
                _mpv.SetMute(_muted);
                UpdateVolumeIcon();
                ShowVolumeHud();
            };
            leftCtrl.Children.Add(_muteBtn);

            _volSlider = new Slider
            {
                Minimum = 0,
                Maximum = 100,
                Value = _volume,
                Width = 82,
                VerticalAlignment = VerticalAlignment.Center,
                Margin = new Thickness(2, 0, 12, 0),
                IsMoveToPointEnabled = true
            };
            _volSlider.ValueChanged += delegate
            {
                _volume = _volSlider.Value;
                if (_volume > 0 && _muted)
                {
                    _muted = false;
                    _mpv.SetMute(false);
                }
                _mpv.SetVolume(_volume);
                _store.SavePref("volume", Math.Round(_volume));
                UpdateVolumeIcon();
            };
            leftCtrl.Children.Add(_volSlider);

            _timeText = new TextBlock
            {
                Text = "00:00 / 00:00",
                FontSize = 13,
                FontWeight = FontWeights.SemiBold,
                Foreground = CinemaTheme.TextBrush,
                VerticalAlignment = VerticalAlignment.Center
            };
            leftCtrl.Children.Add(_timeText);

            _remainText = new TextBlock
            {
                Text = "",
                FontSize = 11.5,
                Foreground = CinemaTheme.Muted2Brush,
                Margin = new Thickness(8, 1, 0, 0),
                VerticalAlignment = VerticalAlignment.Center
            };
            leftCtrl.Children.Add(_remainText);

            Grid.SetColumn(leftCtrl, 0);
            ctrlGrid.Children.Add(leftCtrl);

            var rightCtrl = new StackPanel { Orientation = Orientation.Horizontal, VerticalAlignment = VerticalAlignment.Center };

            _speedBtn = MakePlayerPillBtn("1×");
            _speedBtn.ToolTip = "播放倍速";
            _speedBtn.Click += delegate { TogglePopup("speed"); };
            rightCtrl.Children.Add(_speedBtn);

            _audioBtn = MakePlayerPillBtn("音轨");
            _audioBtn.Visibility = Visibility.Collapsed;
            _audioBtn.Click += delegate { TogglePopup("audio"); };
            rightCtrl.Children.Add(_audioBtn);

            _subBtn = MakePlayerPillBtn("字幕", "subtitles");
            _subBtn.ToolTip = "字幕轨道与设置";
            _subBtn.Click += delegate { TogglePopup("sub"); };
            rightCtrl.Children.Add(_subBtn);

            _qualityBtn = MakePlayerPillBtn("清晰度");
            _qualityBtn.ToolTip = "切换视频清晰度";
            _qualityBtn.Click += delegate { TogglePopup("quality"); };
            rightCtrl.Children.Add(_qualityBtn);

            _fsBtn = CinemaTheme.CreateIconButton("maximize", 38, 18);
            _fsBtn.Margin = new Thickness(4, 0, 0, 0);
            _fsBtn.ToolTip = "全屏 (F)";
            _fsBtn.Click += delegate
            {
                if (_onToggleFullscreen != null) _onToggleFullscreen();
                UpdateFullscreenIcon();
            };
            rightCtrl.Children.Add(_fsBtn);

            Grid.SetColumn(rightCtrl, 1);
            ctrlGrid.Children.Add(rightCtrl);
            botStack.Children.Add(ctrlGrid);
            _bottomBar.Child = botStack;
            _bottomArea.Children.Add(_bottomBar);
            _root.Children.Add(_bottomArea);

            /* ---------------- POPUP BACKDROP & ANIMATED CONTAINER ---------------- */
            _popupBackdrop = new Border
            {
                Background = new SolidColorBrush(Color.FromArgb(1, 0, 0, 0)),
                Visibility = Visibility.Collapsed
            };
            _popupBackdrop.MouseDown += delegate(object s, MouseButtonEventArgs e)
            {
                e.Handled = true;
                ClosePopups();
            };
            _root.Children.Add(_popupBackdrop);

            _popupTx = new TranslateTransform(0, 14);
            _popupScale = new ScaleTransform(0.95, 0.95);
            var popGroup = new TransformGroup();
            popGroup.Children.Add(_popupScale);
            popGroup.Children.Add(_popupTx);
            _popupContainer = new Border
            {
                HorizontalAlignment = HorizontalAlignment.Right,
                VerticalAlignment = VerticalAlignment.Bottom,
                Margin = new Thickness(0, 0, 32, 118),
                MinWidth = 240,
                MaxWidth = 340,
                MaxHeight = 440,
                CornerRadius = new CornerRadius(16),
                Background = new SolidColorBrush(Color.FromArgb(244, 15, 18, 29)),
                BorderBrush = CinemaTheme.LineStrongBrush,
                BorderThickness = new Thickness(1),
                Padding = new Thickness(10),
                Opacity = 0,
                RenderTransformOrigin = new Point(0.85, 1.0),
                RenderTransform = popGroup,
                Visibility = Visibility.Collapsed,
                Effect = new DropShadowEffect { Color = Colors.Black, BlurRadius = 28, ShadowDepth = 8, Opacity = 0.65 }
            };
            var popScroll = new ScrollViewer
            {
                VerticalScrollBarVisibility = ScrollBarVisibility.Auto,
                HorizontalScrollBarVisibility = ScrollBarVisibility.Disabled
            };
            _popupContent = new StackPanel();
            popScroll.Content = _popupContent;
            _popupContainer.Child = popScroll;
            _root.Children.Add(_popupContainer);

            /* ---------------- ANIMATED EPISODE DRAWER ---------------- */
            _drawerTx = new TranslateTransform(350, 0);
            _episodeDrawer = new Border
            {
                HorizontalAlignment = HorizontalAlignment.Right,
                VerticalAlignment = VerticalAlignment.Stretch,
                Width = 346,
                Background = new SolidColorBrush(Color.FromArgb(244, 12, 14, 22)),
                BorderBrush = CinemaTheme.LineStrongBrush,
                BorderThickness = new Thickness(1, 0, 0, 0),
                Padding = new Thickness(20),
                RenderTransform = _drawerTx,
                Visibility = Visibility.Collapsed,
                Effect = new DropShadowEffect { Color = Colors.Black, BlurRadius = 32, ShadowDepth = 0, Opacity = 0.7 }
            };
            var epDock = new DockPanel();
            var epHead = new Grid { Margin = new Thickness(0, 0, 0, 14) };
            epHead.Children.Add(new TextBlock
            {
                Text = "选集播放",
                FontSize = 17,
                FontWeight = FontWeights.Bold,
                Foreground = CinemaTheme.TextBrush,
                VerticalAlignment = VerticalAlignment.Center
            });
            var epClose = CinemaTheme.CreateIconButton("close", 32, 15);
            epClose.HorizontalAlignment = HorizontalAlignment.Right;
            epClose.Click += delegate { ClosePopups(); };
            epHead.Children.Add(epClose);
            DockPanel.SetDock(epHead, Dock.Top);
            epDock.Children.Add(epHead);

            _seasonBar = new StackPanel { Orientation = Orientation.Horizontal, Margin = new Thickness(0, 0, 0, 12) };
            DockPanel.SetDock(_seasonBar, Dock.Top);
            epDock.Children.Add(_seasonBar);

            var epScroll = new ScrollViewer { VerticalScrollBarVisibility = ScrollBarVisibility.Auto };
            _episodeGrid = new WrapPanel();
            epScroll.Content = _episodeGrid;
            epDock.Children.Add(epScroll);
            _episodeDrawer.Child = epDock;
            _root.Children.Add(_episodeDrawer);

            /* ---------------- INTERACTIONS ---------------- */
            _root.MouseMove += delegate { WakeUi(); };
            _root.MouseLeftButtonDown += OnRootMouseDown;
            _root.MouseWheel += OnRootMouseWheel;
            PreviewKeyDown += OnOverlayKeyDown;
            Drop += OnSubtitleDrop;

            /* ---------------- TIMERS ---------------- */
            _pollTimer = new DispatcherTimer { Interval = TimeSpan.FromMilliseconds(220) };
            _pollTimer.Tick += OnPollTick;

            _hideTimer = new DispatcherTimer { Interval = TimeSpan.FromSeconds(3.5) };
            _hideTimer.Tick += delegate
            {
                _hideTimer.Stop();
                if (!string.IsNullOrEmpty(_openPopup) || _episodeDrawerOpen || _isDraggingSeek) return;
                if (_mpv.IsReady && !_mpv.GetPaused()) SetUiVisible(false);
            };

            _toastTimer = new DispatcherTimer { Interval = TimeSpan.FromSeconds(2.6) };
            _toastTimer.Tick += delegate
            {
                _toastTimer.Stop();
                _toastPill.BeginAnimation(UIElement.OpacityProperty, new DoubleAnimation(0.0, TimeSpan.FromMilliseconds(220)) { EasingFunction = _easeIn });
                _toastTx.BeginAnimation(TranslateTransform.YProperty, new DoubleAnimation(10.0, TimeSpan.FromMilliseconds(220)) { EasingFunction = _easeIn });
            };

            _volHudTimer = new DispatcherTimer { Interval = TimeSpan.FromSeconds(1.5) };
            _volHudTimer.Tick += delegate
            {
                _volHudTimer.Stop();
                _volHud.BeginAnimation(UIElement.OpacityProperty, new DoubleAnimation(0.0, TimeSpan.FromMilliseconds(240)) { EasingFunction = _easeIn });
            };
        }

        private Button MakeCompactSeekBtn(string label, double deltaSec)
        {
            var btn = new Button
            {
                Content = new TextBlock
                {
                    Text = label,
                    FontSize = 11.5,
                    FontWeight = FontWeights.SemiBold,
                    Foreground = CinemaTheme.MutedBrush
                },
                Height = 30,
                Padding = new Thickness(8, 0, 8, 0),
                Margin = new Thickness(2, 0, 2, 0),
                Background = Brushes.Transparent,
                BorderThickness = new Thickness(0),
                Cursor = Cursors.Hand,
                ToolTip = deltaSec < 0 ? "快退 10 秒 (←)" : "快进 10 秒 (→)",
                Template = CinemaTheme.RoundedButtonTemplate(15)
            };
            btn.MouseEnter += delegate
            {
                btn.Background = CinemaTheme.GlassLightBrush;
                ((TextBlock)btn.Content).Foreground = CinemaTheme.Accent2Brush;
            };
            btn.MouseLeave += delegate
            {
                btn.Background = Brushes.Transparent;
                ((TextBlock)btn.Content).Foreground = CinemaTheme.MutedBrush;
            };
            btn.Click += delegate { SeekWithFeedback(deltaSec); };
            return btn;
        }

        private void TogglePlayPauseWithFeedback()
        {
            bool willPause = !_mpv.GetPaused();
            _mpv.TogglePause();
            ShowCenterFeedback(willPause ? "pause" : "play", willPause ? "已暂停" : "继续播放");
            WakeUi();
        }

        private void SeekWithFeedback(double deltaSec)
        {
            _mpv.SeekRelative(deltaSec);
            string txt = deltaSec > 0 ? ("+" + (int)deltaSec + "s") : ((int)deltaSec + "s");
            ShowCenterFeedback(deltaSec > 0 ? "skipNext" : "skipPrev", txt);
            WakeUi();
        }

        private void ShowCenterFeedback(string iconName, string label)
        {
            _centerBadgeContent.Children.Clear();
            var ic = CinemaTheme.MakeIcon(iconName, 26, CinemaTheme.Accent2Brush);
            _centerBadgeContent.Children.Add(ic);
            if (!string.IsNullOrEmpty(label))
            {
                _centerBadgeContent.Children.Add(new TextBlock
                {
                    Text = label,
                    FontSize = 15,
                    FontWeight = FontWeights.Bold,
                    Foreground = CinemaTheme.TextBrush,
                    VerticalAlignment = VerticalAlignment.Center,
                    Margin = new Thickness(10, 0, 0, 0)
                });
            }

            var fade = new DoubleAnimationUsingKeyFrames();
            fade.KeyFrames.Add(new EasingDoubleKeyFrame(0.0, KeyTime.FromTimeSpan(TimeSpan.Zero)));
            fade.KeyFrames.Add(new EasingDoubleKeyFrame(0.96, KeyTime.FromTimeSpan(TimeSpan.FromMilliseconds(110)), _easeOut));
            fade.KeyFrames.Add(new EasingDoubleKeyFrame(0.96, KeyTime.FromTimeSpan(TimeSpan.FromMilliseconds(360))));
            fade.KeyFrames.Add(new EasingDoubleKeyFrame(0.0, KeyTime.FromTimeSpan(TimeSpan.FromMilliseconds(620)), _easeIn));
            _centerBadge.BeginAnimation(UIElement.OpacityProperty, fade);

            var scaleX = new DoubleAnimationUsingKeyFrames();
            scaleX.KeyFrames.Add(new EasingDoubleKeyFrame(0.76, KeyTime.FromTimeSpan(TimeSpan.Zero)));
            scaleX.KeyFrames.Add(new EasingDoubleKeyFrame(1.0, KeyTime.FromTimeSpan(TimeSpan.FromMilliseconds(140)), _easeOut));
            scaleX.KeyFrames.Add(new EasingDoubleKeyFrame(1.08, KeyTime.FromTimeSpan(TimeSpan.FromMilliseconds(620)), _easeIn));
            _centerBadgeScale.BeginAnimation(ScaleTransform.ScaleXProperty, scaleX);
            _centerBadgeScale.BeginAnimation(ScaleTransform.ScaleYProperty, scaleX.Clone());
        }

        private void ShowVolumeHud()
        {
            double pct = _muted ? 0 : Math.Max(0, Math.Min(100, _volume));
            _volHudFill.Width = 110.0 * (pct / 100.0);
            _volHudText.Text = _muted ? "静音" : (Math.Round(pct) + "%");
            _volHud.BeginAnimation(UIElement.OpacityProperty, new DoubleAnimation(1.0, TimeSpan.FromMilliseconds(140)) { EasingFunction = _easeOut });
            _volHudTimer.Stop();
            _volHudTimer.Start();
        }

        private Button MakePlayerPillBtn(string text, string iconName = null)
        {
            var sp = new StackPanel { Orientation = Orientation.Horizontal, VerticalAlignment = VerticalAlignment.Center };
            if (!string.IsNullOrEmpty(iconName))
            {
                var ic = CinemaTheme.MakeIcon(iconName, 16, CinemaTheme.TextBrush);
                ic.Margin = new Thickness(0, 0, 6, 0);
                sp.Children.Add(ic);
            }
            sp.Children.Add(new TextBlock
            {
                Text = text,
                FontSize = 13,
                FontWeight = FontWeights.SemiBold,
                Foreground = CinemaTheme.TextBrush,
                VerticalAlignment = VerticalAlignment.Center
            });
            var btn = new Button
            {
                Content = sp,
                Height = 34,
                Padding = new Thickness(12, 0, 12, 0),
                Margin = new Thickness(4, 0, 0, 0),
                Background = new SolidColorBrush(Color.FromArgb(24, 255, 255, 255)),
                BorderBrush = CinemaTheme.LineBrush,
                BorderThickness = new Thickness(1),
                Cursor = Cursors.Hand,
                Template = CinemaTheme.RoundedButtonTemplate(17)
            };
            btn.MouseEnter += delegate { btn.Background = CinemaTheme.GlassHoverBrush; };
            btn.MouseLeave += delegate { btn.Background = new SolidColorBrush(Color.FromArgb(24, 255, 255, 255)); };
            return btn;
        }

        private static void SetPillBtnText(Button btn, string text, string iconName = null, bool active = false)
        {
            var fg = active ? CinemaTheme.Accent2Brush : CinemaTheme.TextBrush;
            var sp = new StackPanel { Orientation = Orientation.Horizontal, VerticalAlignment = VerticalAlignment.Center };
            if (!string.IsNullOrEmpty(iconName))
            {
                var ic = CinemaTheme.MakeIcon(iconName, 16, fg);
                ic.Margin = new Thickness(0, 0, 6, 0);
                sp.Children.Add(ic);
            }
            sp.Children.Add(new TextBlock
            {
                Text = text,
                FontSize = 13,
                FontWeight = FontWeights.SemiBold,
                Foreground = fg,
                VerticalAlignment = VerticalAlignment.Center
            });
            btn.Content = sp;
            btn.BorderBrush = active ? CinemaTheme.AccentBorderBrush : CinemaTheme.LineBrush;
        }

        public void SyncBoundsTo(FrameworkElement hostElement)
        {
            if (hostElement == null || !IsVisible) return;
            try
            {
                if (PresentationSource.FromVisual(hostElement) == null) return;
                Point topLeft = hostElement.PointToScreen(new Point(0, 0));
                var source = PresentationSource.FromVisual(hostElement);
                double dpiX = source.CompositionTarget.TransformToDevice.M11;
                double dpiY = source.CompositionTarget.TransformToDevice.M22;
                Left = topLeft.X / dpiX;
                Top = topLeft.Y / dpiY;
                Width = Math.Max(100, hostElement.ActualWidth);
                Height = Math.Max(100, hostElement.ActualHeight);
            }
            catch { }
        }

        public void OpenMedia(MediaItem item, MediaFile file)
        {
            _item = item;
            _file = file ?? (item.Files.Count > 0 ? item.Files[0] : null);
            if (_file == null) return;

            _cloudSubs = item.Subtitles != null ? new List<SubtitleTrack>(item.Subtitles) : new List<SubtitleTrack>();
            _activeExternalSubPath = "";
            _activeCloudSubFid = "";
            _subEnabled = true;
            _eofHandled = false;
            _lastDuration = 0;
            _lastTimePos = 0;

            _titleText.Text = item.DisplayTitle;
            _epText.Text = (item.Kind == "tv" && _file.Episode.HasValue)
                ? ("第 " + _file.Episode.Value + " 集")
                : "";

            bool isMultiEp = item.Kind == "tv" && item.Files.Count > 1;
            _epToggleBtn.Visibility = isMultiEp ? Visibility.Visible : Visibility.Collapsed;
            _prevBtn.Visibility = isMultiEp && GetAdjacentEpisode(-1) != null ? Visibility.Visible : Visibility.Collapsed;
            _nextBtn.Visibility = isMultiEp && GetAdjacentEpisode(1) != null ? Visibility.Visible : Visibility.Collapsed;
            if (isMultiEp) _activeSeason = _file.Season ?? item.Season ?? 1;

            ClosePopups();
            WakeUi();
            UpdateFullscreenIcon();
            _pollTimer.Start();

            ReloadCurrentAsync(false);
        }

        private bool Is115Current()
        {
            return (_file != null && _file.Provider == "115") || (_item != null && _item.Provider == "115");
        }

        private void ApplyHeadersForCurrentVariant()
        {
            if (Is115Current() || (_currentVariant != null && !string.IsNullOrEmpty(_currentVariant.UserAgent)))
            {
                string ck = (_currentVariant != null && !string.IsNullOrEmpty(_currentVariant.Cookie))
                    ? _currentVariant.Cookie : (_net115 != null ? _net115.Cookie : "");
                string ua = (_currentVariant != null && !string.IsNullOrEmpty(_currentVariant.UserAgent))
                    ? _currentVariant.UserAgent : Netdisk115Client.UA_115_BROWSER;
                string rf = (_currentVariant != null && !string.IsNullOrEmpty(_currentVariant.Referer))
                    ? _currentVariant.Referer : Netdisk115Client.REFERER_115;
                _mpv.SetCookieHeaders(ck, rf, Netdisk115Client.ORIGIN_115, ua);
            }
            else
            {
                _mpv.SetCookieHeaders(_quark.Cookie);
            }
        }

        private static bool IsChineseSubTrack(MpvTrackInfo t)
        {
            string s = ((t.Lang ?? "") + " " + (t.Title ?? "")).ToLowerInvariant();
            return System.Text.RegularExpressions.Regex.IsMatch(s, @"(zh|chi|chs|cht|zho|cmn|\bsc\b|\btc\b|中文|简|繁|双语|中英|国语)");
        }

        private async Task EnsureBestEmbeddedSubtitleAsync(int gen)
        {
            for (int i = 0; i < 36; i++)
            {
                if (gen != _loadGeneration) return;
                if (_mpv.GetDuration() > 0 && _mpv.GetInt64("video-params/w", 0) > 0) break;
                await Task.Delay(250);
            }
            if (gen != _loadGeneration || !_subEnabled || !string.IsNullOrEmpty(_activeExternalSubPath)) return;

            var embSubs = _mpv.GetTracks().FindAll(delegate(MpvTrackInfo t) { return t.Type == "sub" && !t.External; });
            if (embSubs.Count == 0) return;

            var sel = embSubs.Find(delegate(MpvTrackInfo t) { return t.Selected; });
            var zhBest = embSubs.Find(IsChineseSubTrack);
            var pick = zhBest ?? sel ?? embSubs[0];
            if (pick != null)
            {
                _mpv.SetSubTrack(pick.Id);
                _mpv.SetSubVisible(true);
                _mpv.SetSubScale(_subScale);
                _mpv.SetSubDelay(_subDelay);
                UpdateSubBtnState();
            }
        }

        private async void ReloadCurrentAsync(bool forceRefresh)
        {
            int gen = ++_loadGeneration;
            _errorOverlay.Visibility = Visibility.Collapsed;
            ShowLoading(Is115Current() ? "正在从 115 获取高清视频流…" : "正在获取高清视频流…");

            try
            {
                string prefRes = _store.GetPrefStr("quality", "auto");
                if (Is115Current() && _net115 != null)
                {
                    _streamInfo = await _net115.GetPlayStreamAsync(_file.Fid, prefRes, forceRefresh);
                    if (gen != _loadGeneration) return;
                }
                else
                {
                    _streamInfo = await _quark.GetTranscodeStreamAsync(_file.Fid, prefRes, forceRefresh);
                    if (gen != _loadGeneration) return;

                    if (_streamInfo == null || _streamInfo.Selected == null)
                    {
                        string dlUrl = await _quark.GetDownloadUrlAsync(_file.Fid, forceRefresh);
                        if (gen != _loadGeneration) return;
                        var directVar = new VideoVariant { Resolution = "raw", Url = dlUrl, Format = "direct" };
                        _streamInfo = new PlayStreamInfo
                        {
                            Fid = _file.Fid,
                            Selected = directVar,
                            All = new List<VideoVariant> { directVar }
                        };
                    }
                }

                _currentVariant = _streamInfo.Selected;
                UpdateQualityLabel();

                // Compute resume position
                double startSec = 0;
                var saved = _store.GetFileProgress(_item.Id, _file.Fid);
                if (saved != null && saved.Time > 20 && (saved.Duration <= 0 || saved.Time < saved.Duration - 20))
                {
                    startSec = saved.Time;
                    ShowToast("已从 " + FmtTime(startSec) + " 继续播放");
                }

                ApplyHeadersForCurrentVariant();
                _mpv.SetVolume(_volume);
                _mpv.SetMute(_muted);
                _mpv.SetSpeed(_speed);
                _mpv.SetSubScale(_subScale);
                _mpv.SetSubDelay(_subDelay);
                SetPillBtnText(_speedBtn, _speed.ToString("0.##", CultureInfo.InvariantCulture) + "×");
                UpdateVolumeIcon();

                _mpv.LoadMedia(_currentVariant.Url, startSec);

                // Auto-download & load best-matched cloud subtitle, OR auto-pick best embedded subtitle!
                if (_cloudSubs.Count > 0)
                {
                    var defSub = PickBestSubtitleForFile(_cloudSubs, _file);
                    if (defSub != null)
                        await AttachCloudSubtitleAsync(defSub, gen, true);
                }
                else
                {
                    await EnsureBestEmbeddedSubtitleAsync(gen);
                }
            }
            catch (Exception ex)
            {
                if (gen != _loadGeneration) return;
                HideLoading();
                ShowError(ex.Message);
            }
        }

        private static SubtitleTrack PickBestSubtitleForFile(List<SubtitleTrack> subs, MediaFile file)
        {
            if (subs == null || subs.Count == 0) return null;
            if (file != null && file.Episode.HasValue)
            {
                int ep = file.Episode.Value;
                var epRegex = new System.Text.RegularExpressions.Regex(@"(?:[Ee][Pp]?0?" + ep + @"\b|第\s*0?" + ep + @"\s*[集话話])");
                var epHit = subs.Find(delegate(SubtitleTrack s) { return epRegex.IsMatch(s.Name ?? ""); });
                if (epHit != null) return epHit;
            }
            if (file != null && !string.IsNullOrEmpty(file.Name))
            {
                string prefix = System.IO.Path.GetFileNameWithoutExtension(file.Name).ToLowerInvariant();
                if (prefix.Length > 18) prefix = prefix.Substring(0, 18);
                if (prefix.Length >= 4)
                {
                    var prefHit = subs.Find(delegate(SubtitleTrack s)
                    {
                        return (s.Name ?? "").ToLowerInvariant().StartsWith(prefix);
                    });
                    if (prefHit != null) return prefHit;
                }
            }
            return subs.Find(delegate(SubtitleTrack s) { return s.IsDefault; }) ?? subs[0];
        }

        private async Task AttachCloudSubtitleAsync(SubtitleTrack sub, int gen, bool silent = false)
        {
            if (sub == null) return;
            try
            {
                string localPath = (sub.Provider == "115" && _net115 != null)
                    ? await _net115.DownloadSubtitleToLocalAsync(sub)
                    : await _quark.DownloadSubtitleToLocalAsync(sub);
                if (gen != _loadGeneration || string.IsNullOrEmpty(localPath)) return;
                _activeExternalSubPath = localPath;
                _activeCloudSubFid = sub.Fid;
                _subEnabled = true;

                // Wait until mpv has opened the video stream before calling sub-add
                for (int i = 0; i < 40; i++)
                {
                    if (gen != _loadGeneration) return;
                    if (_mpv.GetDuration() > 0 && _mpv.GetInt64("video-params/w", 0) > 0) break;
                    await Task.Delay(250);
                }
                if (gen != _loadGeneration) return;
                _mpv.AddSubtitle(localPath, true);
                _mpv.SetSubScale(_subScale);
                _mpv.SetSubDelay(_subDelay);
                UpdateSubBtnState();
                ShowToast(silent ? ("已加载字幕：" + System.IO.Path.GetFileNameWithoutExtension(sub.Name)) : ("已切换字幕：" + System.IO.Path.GetFileNameWithoutExtension(sub.Name)));
            }
            catch (Exception ex)
            {
                if (!silent) ShowToast("字幕加载失败：" + ex.Message);
            }
        }

        private async void SwitchResolution(VideoVariant target)
        {
            if (target == null || _streamInfo == null) return;
            ClosePopups();

            double keepTime = _mpv.GetTimePos();
            if (keepTime <= 0) keepTime = _lastTimePos;
            bool wasPaused = _mpv.GetPaused();

            // Snapshot active audio & embedded subtitle selection before reloading stream
            var preTracks = _mpv.GetTracks();
            var activeAudio = preTracks.Find(delegate(MpvTrackInfo t) { return t.Type == "audio" && t.Selected; });
            var activeEmbSub = preTracks.Find(delegate(MpvTrackInfo t) { return t.Type == "sub" && t.Selected && !t.External; });
            string keepAudioKey = activeAudio != null ? (activeAudio.Lang + "|" + activeAudio.Title) : "";
            string keepEmbSubKey = (activeEmbSub != null && string.IsNullOrEmpty(_activeExternalSubPath))
                ? (activeEmbSub.Lang + "|" + activeEmbSub.Title) : "";

            _currentVariant = target;
            _store.SavePref("quality", target.Resolution);
            UpdateQualityLabel();
            ShowLoading("正在切换至 " + target.DisplayLabel + "…");

            int gen = ++_loadGeneration;
            try
            {
                // Refresh URL if close to expiry
                if (_streamInfo.ExpiresAt - JsonHelper.NowMs() < 60000)
                {
                    _streamInfo = (Is115Current() && _net115 != null)
                        ? await _net115.GetPlayStreamAsync(_file.Fid, target.Resolution, true)
                        : await _quark.GetTranscodeStreamAsync(_file.Fid, target.Resolution, true);
                    if (gen != _loadGeneration) return;
                    if (_streamInfo != null && _streamInfo.Selected != null)
                        _currentVariant = _streamInfo.Selected;
                }

                ApplyHeadersForCurrentVariant();
                _reattachSubPending = !string.IsNullOrEmpty(_activeExternalSubPath);
                _mpv.LoadMedia(_currentVariant.Url, keepTime);
                if (wasPaused) _mpv.SetPaused(true);

                // Wait for new stream URL to load, then restore subtitle state (including OFF!), audio track & speed
                string targetUrl = _currentVariant.Url;
                for (int i = 0; i < 40; i++)
                {
                    if (gen != _loadGeneration) return;
                    await Task.Delay(250);
                    string curPath = _mpv.GetString("path") ?? "";
                    if (curPath == targetUrl && _mpv.GetDuration() > 0 && _mpv.GetInt64("video-params/w", 0) > 0)
                    {
                        _mpv.SetSpeed(_speed);
                        if (!_subEnabled)
                        {
                            _mpv.SetSubTrack(0);
                            _mpv.SetSubVisible(false);
                        }
                        else if (_reattachSubPending && !string.IsNullOrEmpty(_activeExternalSubPath))
                        {
                            _mpv.AddSubtitle(_activeExternalSubPath, true);
                            _mpv.SetSubScale(_subScale);
                            _mpv.SetSubDelay(_subDelay);
                        }
                        else
                        {
                            var postSubs = _mpv.GetTracks().FindAll(delegate(MpvTrackInfo t) { return t.Type == "sub" && !t.External; });
                            var matchSub = !string.IsNullOrEmpty(keepEmbSubKey)
                                ? postSubs.Find(delegate(MpvTrackInfo t) { return (t.Lang + "|" + t.Title) == keepEmbSubKey; })
                                : null;
                            if (matchSub == null && postSubs.Count > 0)
                                matchSub = postSubs.Find(IsChineseSubTrack) ?? postSubs[0];
                            if (matchSub != null)
                            {
                                _mpv.SetSubTrack(matchSub.Id);
                                _mpv.SetSubVisible(true);
                                _mpv.SetSubScale(_subScale);
                                _mpv.SetSubDelay(_subDelay);
                            }
                        }

                        if (!string.IsNullOrEmpty(keepAudioKey))
                        {
                            var postAudios = _mpv.GetTracks().FindAll(delegate(MpvTrackInfo t) { return t.Type == "audio"; });
                            var matchAud = postAudios.Find(delegate(MpvTrackInfo t) { return (t.Lang + "|" + t.Title) == keepAudioKey; });
                            if (matchAud != null && !matchAud.Selected)
                                _mpv.SetAudioTrack(matchAud.Id);
                        }

                        _reattachSubPending = false;
                        UpdateSubBtnState();
                        HideLoading();
                        break;
                    }
                }
                ShowToast("已切换至 " + _currentVariant.DisplayLabel + (_currentVariant.Height > 0 ? " (" + _currentVariant.Height + "p)" : ""));
            }
            catch (Exception ex)
            {
                HideLoading();
                ShowError("切换清晰度失败：" + ex.Message);
            }
        }

        private void OnPollTick(object sender, EventArgs e)
        {
            if (!_mpv.IsReady) return;

            double dur = _mpv.GetDuration();
            double pos = _mpv.GetTimePos();
            double cache = _mpv.GetCacheEnd();
            bool paused = _mpv.GetPaused();
            bool buffering = _mpv.IsBuffering();

            if (dur > 0)
            {
                _lastDuration = dur;
                HideLoading();
            }
            if (pos > 0) _lastTimePos = pos;

            if (buffering && !paused && _errorOverlay.Visibility != Visibility.Visible)
                ShowLoading("正在缓冲…");
            else if (dur > 0)
                HideLoading();

            // Update Play/Pause icon
            _playBtn.Content = CinemaTheme.MakeIcon(paused ? "play" : "pause", 22, CinemaTheme.TextBrush);

            // Live resolution badge from mpv video-params
            long vw = _mpv.GetInt64("video-params/w", 0);
            long vh = _mpv.GetInt64("video-params/h", 0);
            if (vw > 0 && vh > 0)
            {
                string tag = _currentVariant != null ? _currentVariant.ShortLabel : "";
                _resBadge.Text = (tag.Length > 0 ? tag + " · " : "") + vw + "×" + vh;
            }

            // Show audio button if >1 audio track
            var tracks = _mpv.GetTracks();
            int audioCount = tracks.Count(delegate(MpvTrackInfo t) { return t.Type == "audio"; });
            _audioBtn.Visibility = audioCount > 1 ? Visibility.Visible : Visibility.Collapsed;

            // Update timeline visuals & live cinema clock
            double displayPos = _isDraggingSeek ? _dragSeekTime : pos;
            _timeText.Text = FmtTime(displayPos) + " / " + FmtTime(_lastDuration);
            _clockText.Text = DateTime.Now.ToString("HH:mm");
            if (_lastDuration > displayPos + 1)
                _remainText.Text = "剩余 " + FmtTime(_lastDuration - displayPos);
            else
                _remainText.Text = "";

            double trackW = _seekHitArea.ActualWidth;
            if (trackW > 0 && _lastDuration > 0)
            {
                double pct = Math.Max(0, Math.Min(1, displayPos / _lastDuration));
                double bufPct = Math.Max(0, Math.Min(1, cache / _lastDuration));
                _seekPlayed.Width = trackW * pct;
                _seekBuffered.Width = trackW * bufPct;
                _seekKnob.Margin = new Thickness(Math.Max(0, Math.Min(trackW - 14, trackW * pct - 7)), 0, 0, 0);
            }

            // Periodically save progress every 5s
            long now = JsonHelper.NowMs();
            if (_item != null && _file != null && _lastDuration > 30 && pos > 5 && now - _lastProgressSaveMs >= 5000)
            {
                _lastProgressSaveMs = now;
                _store.SaveProgress(_item.Id, _file.Fid, pos, _lastDuration);
            }

            // Auto advance next episode on EOF
            if (_mpv.IsEofReached() && !_eofHandled && _lastDuration > 10)
            {
                _eofHandled = true;
                SaveProgressNow();
                var next = GetAdjacentEpisode(1);
                if (next != null)
                {
                    ShowToast("即将播放下一集…");
                    OpenMedia(_item, next);
                }
                else
                {
                    WakeUi();
                }
            }
        }

        private void UpdateQualityLabel()
        {
            if (_currentVariant == null) return;
            SetPillBtnText(_qualityBtn, _currentVariant.ShortLabel);
            if (_currentVariant.Width > 0 && _currentVariant.Height > 0)
                _resBadge.Text = _currentVariant.ShortLabel + " · " + _currentVariant.Width + "×" + _currentVariant.Height;
            else
                _resBadge.Text = _currentVariant.DisplayLabel;
        }

        private void UpdateSubBtnState()
        {
            bool active = _subEnabled && (_mpv.GetTracks().Any(delegate(MpvTrackInfo t) { return t.Type == "sub" && t.Selected; }) || !string.IsNullOrEmpty(_activeExternalSubPath));
            SetPillBtnText(_subBtn, "字幕", "subtitles", active);
        }

        private void UpdateVolumeIcon()
        {
            bool isOff = _muted || _volume <= 0.1;
            _muteBtn.Content = CinemaTheme.MakeIcon(isOff ? "volumeOff" : "volume", 18, CinemaTheme.TextBrush);
        }

        public void UpdateFullscreenIcon()
        {
            bool fs = _isFullscreen != null && _isFullscreen();
            _fsBtn.Content = CinemaTheme.MakeIcon(fs ? "minimize" : "maximize", 18, CinemaTheme.TextBrush);
        }

        /* ==================== POPUPS ==================== */

        private void TogglePopup(string kind)
        {
            if (_openPopup == kind) ClosePopups();
            else OpenPopup(kind);
        }

        private void OpenPopup(string kind)
        {
            if (_episodeDrawerOpen)
            {
                _episodeDrawerOpen = false;
                AnimateDrawer(false);
            }
            _openPopup = kind;
            _popupContent.Children.Clear();

            if (kind == "quality") BuildQualityPopup();
            else if (kind == "sub") BuildSubtitlePopup();
            else if (kind == "speed") BuildSpeedPopup();
            else if (kind == "audio") BuildAudioPopup();

            _popupBackdrop.Visibility = Visibility.Visible;
            _popupContainer.Visibility = Visibility.Visible;
            _popupContainer.BeginAnimation(UIElement.OpacityProperty, new DoubleAnimation(0.0, 1.0, TimeSpan.FromMilliseconds(200)) { EasingFunction = _easeOut });
            _popupTx.BeginAnimation(TranslateTransform.YProperty, new DoubleAnimation(14.0, 0.0, TimeSpan.FromMilliseconds(220)) { EasingFunction = _easeOut });
            _popupScale.BeginAnimation(ScaleTransform.ScaleXProperty, new DoubleAnimation(0.95, 1.0, TimeSpan.FromMilliseconds(220)) { EasingFunction = _easeOut });
            _popupScale.BeginAnimation(ScaleTransform.ScaleYProperty, new DoubleAnimation(0.95, 1.0, TimeSpan.FromMilliseconds(220)) { EasingFunction = _easeOut });
            SetUiVisible(true);
            _hideTimer.Stop();
        }

        private void ToggleEpisodeDrawer()
        {
            if (_episodeDrawerOpen)
            {
                ClosePopups();
                return;
            }
            _openPopup = "";
            _popupContainer.Visibility = Visibility.Collapsed;
            _episodeDrawerOpen = true;
            BuildEpisodeDrawer();
            _popupBackdrop.Visibility = Visibility.Visible;
            AnimateDrawer(true);
            SetUiVisible(true);
            _hideTimer.Stop();
        }

        private void AnimateDrawer(bool open)
        {
            if (open)
            {
                _episodeDrawer.Visibility = Visibility.Visible;
                _drawerTx.BeginAnimation(TranslateTransform.XProperty, new DoubleAnimation(350.0, 0.0, TimeSpan.FromMilliseconds(260)) { EasingFunction = _easeOut });
            }
            else
            {
                var slideOut = new DoubleAnimation(350.0, TimeSpan.FromMilliseconds(220)) { EasingFunction = _easeIn };
                slideOut.Completed += delegate
                {
                    if (!_episodeDrawerOpen) _episodeDrawer.Visibility = Visibility.Collapsed;
                };
                _drawerTx.BeginAnimation(TranslateTransform.XProperty, slideOut);
            }
        }

        private void ClosePopups()
        {
            bool hadPopup = !string.IsNullOrEmpty(_openPopup);
            bool hadDrawer = _episodeDrawerOpen;
            _openPopup = "";
            _episodeDrawerOpen = false;
            _popupBackdrop.Visibility = Visibility.Collapsed;

            if (hadPopup)
            {
                var fadeOut = new DoubleAnimation(0.0, TimeSpan.FromMilliseconds(160)) { EasingFunction = _easeIn };
                fadeOut.Completed += delegate
                {
                    if (string.IsNullOrEmpty(_openPopup)) _popupContainer.Visibility = Visibility.Collapsed;
                };
                _popupContainer.BeginAnimation(UIElement.OpacityProperty, fadeOut);
                _popupTx.BeginAnimation(TranslateTransform.YProperty, new DoubleAnimation(10.0, TimeSpan.FromMilliseconds(160)) { EasingFunction = _easeIn });
            }
            else
            {
                _popupContainer.Visibility = Visibility.Collapsed;
            }

            if (hadDrawer) AnimateDrawer(false);
            else _episodeDrawer.Visibility = Visibility.Collapsed;

            WakeUi();
        }

        private void AddPopupHeader(string title)
        {
            _popupContent.Children.Add(new TextBlock
            {
                Text = title,
                FontSize = 11.5,
                FontWeight = FontWeights.Bold,
                Foreground = CinemaTheme.Muted2Brush,
                Margin = new Thickness(10, 4, 10, 8)
            });
            _popupContent.Children.Add(new Border { Height = 1, Background = CinemaTheme.LineBrush, Margin = new Thickness(4, 0, 4, 6) });
        }

        private Button AddPopupItem(string label, string subLabel, bool active, Action onClick)
        {
            var g = new Grid();
            g.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });
            g.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
            g.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });

            var tb = new TextBlock
            {
                Text = label,
                FontSize = 13.5,
                FontWeight = active ? FontWeights.Bold : FontWeights.Normal,
                Foreground = active ? CinemaTheme.Accent2Brush : CinemaTheme.TextBrush,
                TextTrimming = TextTrimming.CharacterEllipsis,
                VerticalAlignment = VerticalAlignment.Center
            };
            Grid.SetColumn(tb, 0);
            g.Children.Add(tb);

            if (!string.IsNullOrEmpty(subLabel))
            {
                var sb = new TextBlock
                {
                    Text = subLabel,
                    FontSize = 11.5,
                    Foreground = CinemaTheme.Muted2Brush,
                    Margin = new Thickness(10, 0, 6, 0),
                    VerticalAlignment = VerticalAlignment.Center
                };
                Grid.SetColumn(sb, 1);
                g.Children.Add(sb);
            }

            if (active)
            {
                var ck = CinemaTheme.MakeIcon("check", 15, CinemaTheme.AccentBrush);
                ck.Margin = new Thickness(6, 0, 0, 0);
                Grid.SetColumn(ck, 2);
                g.Children.Add(ck);
            }

            var btn = new Button
            {
                Content = g,
                HorizontalContentAlignment = HorizontalAlignment.Stretch,
                Padding = new Thickness(10, 9, 10, 9),
                Background = active ? CinemaTheme.AccentSoftBrush : Brushes.Transparent,
                BorderThickness = new Thickness(0),
                Cursor = Cursors.Hand,
                Template = CinemaTheme.RoundedButtonTemplate(8)
            };
            btn.MouseEnter += delegate { if (!active) btn.Background = CinemaTheme.GlassLightBrush; };
            btn.MouseLeave += delegate { if (!active) btn.Background = Brushes.Transparent; };
            btn.Click += delegate { if (onClick != null) onClick(); };
            _popupContent.Children.Add(btn);
            return btn;
        }

        private void BuildQualityPopup()
        {
            AddPopupHeader("清晰度切换");
            if (_streamInfo == null || _streamInfo.All.Count == 0)
            {
                AddPopupItem("默认画质", "", true, delegate { ClosePopups(); });
                return;
            }
            foreach (var v in _streamInfo.All)
            {
                var localV = v;
                bool isCur = _currentVariant != null && string.Equals(_currentVariant.Resolution, localV.Resolution, StringComparison.OrdinalIgnoreCase);
                string dim = localV.Resolution == "raw"
                    ? "含内嵌字幕/多音轨/杜比视界"
                    : (localV.Height > 0 ? (localV.Width + "×" + localV.Height) : "");
                AddPopupItem(localV.DisplayLabel, dim, isCur, delegate { SwitchResolution(localV); });
            }
        }

        private void BuildSpeedPopup()
        {
            AddPopupHeader("播放速度");
            double[] rates = { 0.5, 0.75, 1.0, 1.25, 1.5, 2.0 };
            foreach (var r in rates)
            {
                double lr = r;
                bool active = Math.Abs(_speed - lr) < 0.01;
                AddPopupItem(lr.ToString("0.##", CultureInfo.InvariantCulture) + "×", lr == 1.0 ? "正常" : "", active, delegate
                {
                    _speed = lr;
                    _mpv.SetSpeed(lr);
                    _store.SavePref("speed", lr);
                    SetPillBtnText(_speedBtn, lr.ToString("0.##", CultureInfo.InvariantCulture) + "×");
                    ShowToast("播放速度 " + lr.ToString("0.##", CultureInfo.InvariantCulture) + "×");
                    ClosePopups();
                });
            }
        }

        private void BuildAudioPopup()
        {
            AddPopupHeader("音轨切换");
            var audios = _mpv.GetTracks().FindAll(delegate(MpvTrackInfo t) { return t.Type == "audio"; });
            foreach (var a in audios)
            {
                var la = a;
                AddPopupItem(la.DisplayName, la.Codec.ToUpperInvariant(), la.Selected, delegate
                {
                    _mpv.SetAudioTrack(la.Id);
                    ShowToast("已切换音轨：" + la.DisplayName);
                    ClosePopups();
                });
            }
        }

        private void BuildSubtitlePopup()
        {
            AddPopupHeader("字幕轨道");

            var mpvSubs = _mpv.GetTracks().FindAll(delegate(MpvTrackInfo t) { return t.Type == "sub"; });
            bool anyActive = _subEnabled && mpvSubs.Any(delegate(MpvTrackInfo t) { return t.Selected; });

            // If playing cloud transcode stream with 0 embedded subtitles, offer 1-click switch to Original direct link!
            if (_currentVariant != null && !string.Equals(_currentVariant.Resolution, "raw", StringComparison.OrdinalIgnoreCase) &&
                mpvSubs.FindAll(delegate(MpvTrackInfo t) { return !t.External; }).Count == 0 && _streamInfo != null)
            {
                var rawVar = _streamInfo.All.Find(delegate(VideoVariant v) { return string.Equals(v.Resolution, "raw", StringComparison.OrdinalIgnoreCase); });
                if (rawVar != null)
                {
                    var tipBtn = AddPopupItem("切换「原画直链」加载内嵌字幕", "转码流不含内封字幕", false, delegate
                    {
                        _subEnabled = true;
                        _activeCloudSubFid = "";
                        _activeExternalSubPath = "";
                        SwitchResolution(rawVar);
                    });
                    tipBtn.Background = CinemaTheme.AccentSoftBrush;
                }
            }

            AddPopupItem("关闭字幕", "", !anyActive, delegate
            {
                _subEnabled = false;
                _activeCloudSubFid = "";
                _activeExternalSubPath = "";
                _mpv.SetSubTrack(0);
                _mpv.SetSubVisible(false);
                UpdateSubBtnState();
                ShowToast("已关闭字幕");
                ClosePopups();
            });

            // 1. Quark Cloud external subtitles
            foreach (var cs in _cloudSubs)
            {
                var lcs = cs;
                bool active = _subEnabled && _activeCloudSubFid == lcs.Fid && anyActive;
                string shortName = System.IO.Path.GetFileNameWithoutExtension(lcs.Name);
                AddPopupItem(shortName, "网盘 · " + lcs.Ext.ToUpperInvariant(), active, async delegate
                {
                    ClosePopups();
                    ShowToast("正在加载网盘字幕…");
                    await AttachCloudSubtitleAsync(lcs, _loadGeneration, false);
                });
            }

            // 2. Embedded / locally added mpv tracks (avoid duplicate listing of the currently loaded cloud sub)
            foreach (var ms in mpvSubs)
            {
                if (ms.External && !string.IsNullOrEmpty(_activeExternalSubPath) &&
                    string.Equals(ms.ExternalFilename, _activeExternalSubPath, StringComparison.OrdinalIgnoreCase))
                    continue;
                var lms = ms;
                AddPopupItem(lms.DisplayName, lms.External ? "本地" : "内挂", _subEnabled && lms.Selected, delegate
                {
                    _subEnabled = true;
                    _activeCloudSubFid = "";
                    _activeExternalSubPath = lms.External ? (lms.ExternalFilename ?? "") : "";
                    _mpv.SetSubTrack(lms.Id);
                    _mpv.SetSubVisible(true);
                    UpdateSubBtnState();
                    ShowToast("已切换字幕：" + lms.DisplayName);
                    ClosePopups();
                });
            }

            // 3. Load local subtitle file button
            AddPopupItem("+ 加载本地字幕文件…", "SRT / ASS / VTT", false, delegate
            {
                ClosePopups();
                PickLocalSubtitle();
            });

            // 4. Subtitle size & delay tuning
            _popupContent.Children.Add(new Border { Height = 1, Background = CinemaTheme.LineBrush, Margin = new Thickness(4, 8, 4, 8) });

            _popupContent.Children.Add(BuildTuneRow("字号", Math.Round(_subScale * 100) + "%",
                delegate
                {
                    _subScale = Math.Max(0.5, Math.Round(_subScale - 0.1, 2));
                    _mpv.SetSubScale(_subScale);
                    _store.SavePref("subScale", _subScale);
                    OpenPopup("sub");
                },
                delegate
                {
                    _subScale = Math.Min(2.2, Math.Round(_subScale + 0.1, 2));
                    _mpv.SetSubScale(_subScale);
                    _store.SavePref("subScale", _subScale);
                    OpenPopup("sub");
                }));

            _popupContent.Children.Add(BuildTuneRow("同步", (_subDelay >= 0 ? "+" : "") + _subDelay.ToString("0.0", CultureInfo.InvariantCulture) + "s",
                delegate
                {
                    _subDelay = Math.Round(_subDelay - 0.5, 1);
                    _mpv.SetSubDelay(_subDelay);
                    OpenPopup("sub");
                },
                delegate
                {
                    _subDelay = Math.Round(_subDelay + 0.5, 1);
                    _mpv.SetSubDelay(_subDelay);
                    OpenPopup("sub");
                }));

            _popupContent.Children.Add(new TextBlock
            {
                Text = "提示：也可以直接把本地 .ass / .srt 字幕文件拖进播放画面",
                FontSize = 11,
                Foreground = CinemaTheme.Muted2Brush,
                TextWrapping = TextWrapping.Wrap,
                Margin = new Thickness(10, 6, 10, 2)
            });
        }

        private UIElement BuildTuneRow(string label, string valText, Action onMinus, Action onPlus)
        {
            var g = new Grid { Margin = new Thickness(10, 4, 10, 4) };
            g.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });
            g.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });

            g.Children.Add(new TextBlock
            {
                Text = label,
                FontSize = 12.5,
                Foreground = CinemaTheme.MutedBrush,
                VerticalAlignment = VerticalAlignment.Center
            });

            var ctrl = new StackPanel { Orientation = Orientation.Horizontal, VerticalAlignment = VerticalAlignment.Center };
            var minus = CinemaTheme.CreateGlassButton("−", null, 26, 13);
            minus.Width = 30;
            minus.Padding = new Thickness(0);
            minus.Click += delegate { onMinus(); };
            var val = new TextBlock
            {
                Text = valText,
                FontSize = 12,
                Foreground = CinemaTheme.Accent2Brush,
                Width = 48,
                TextAlignment = TextAlignment.Center,
                VerticalAlignment = VerticalAlignment.Center
            };
            var plus = CinemaTheme.CreateGlassButton("+", null, 26, 13);
            plus.Width = 30;
            plus.Padding = new Thickness(0);
            plus.Click += delegate { onPlus(); };
            ctrl.Children.Add(minus);
            ctrl.Children.Add(val);
            ctrl.Children.Add(plus);
            Grid.SetColumn(ctrl, 1);
            g.Children.Add(ctrl);
            return g;
        }

        private void PickLocalSubtitle()
        {
            var dlg = new OpenFileDialog
            {
                Title = "选择字幕文件",
                Filter = "字幕文件 (*.ass;*.ssa;*.srt;*.vtt)|*.ass;*.ssa;*.srt;*.vtt|所有文件 (*.*)|*.*"
            };
            if (dlg.ShowDialog(this) == true && File.Exists(dlg.FileName))
            {
                LoadLocalSubtitleFile(dlg.FileName);
            }
        }

        private void OnSubtitleDrop(object sender, DragEventArgs e)
        {
            try
            {
                if (!e.Data.GetDataPresent(DataFormats.FileDrop)) return;
                var files = e.Data.GetData(DataFormats.FileDrop) as string[];
                if (files == null) return;
                foreach (var f in files)
                {
                    if (MediaParser.IsSubtitle(f))
                    {
                        LoadLocalSubtitleFile(f);
                        break;
                    }
                }
            }
            catch { }
        }

        private void LoadLocalSubtitleFile(string filePath)
        {
            try
            {
                byte[] bytes = File.ReadAllBytes(filePath);
                string utf8Path = _store.SaveSubtitleUtf8("local:" + filePath, System.IO.Path.GetFileName(filePath), bytes);
                _activeExternalSubPath = utf8Path;
                _activeCloudSubFid = "";
                _subEnabled = true;
                _mpv.AddSubtitle(utf8Path, true);
                _mpv.SetSubScale(_subScale);
                _mpv.SetSubDelay(_subDelay);
                UpdateSubBtnState();
                ShowToast("已加载本地字幕：" + System.IO.Path.GetFileName(filePath));
            }
            catch (Exception ex)
            {
                ShowToast("加载字幕失败：" + ex.Message);
            }
        }

        private void BuildEpisodeDrawer()
        {
            _seasonBar.Children.Clear();
            _episodeGrid.Children.Clear();
            if (_item == null) return;

            var seasons = _item.Files.Select(delegate(MediaFile f) { return f.Season ?? _item.Season ?? 1; }).Distinct().OrderBy(delegate(int x) { return x; }).ToList();
            if (seasons.Count > 1)
            {
                foreach (var s in seasons)
                {
                    int ls = s;
                    bool active = ls == _activeSeason;
                    var btn = active
                        ? CinemaTheme.CreateIvoryButton("第 " + ls + " 季", null, 30, 12.5)
                        : CinemaTheme.CreateGlassButton("第 " + ls + " 季", null, 30, 12.5);
                    btn.Margin = new Thickness(0, 0, 8, 0);
                    btn.Click += delegate
                    {
                        _activeSeason = ls;
                        BuildEpisodeDrawer();
                    };
                    _seasonBar.Children.Add(btn);
                }
            }

            var eps = _item.Files
                .Where(delegate(MediaFile f) { return (f.Season ?? _item.Season ?? 1) == _activeSeason; })
                .OrderBy(delegate(MediaFile f) { return f.Episode ?? 0; })
                .ToList();

            foreach (var ep in eps)
            {
                var lep = ep;
                bool isCur = _file != null && lep.Fid == _file.Fid;
                string num = lep.Episode.HasValue ? lep.Episode.Value.ToString("00") : "—";
                var btn = new Button
                {
                    Content = new TextBlock
                    {
                        Text = num,
                        FontSize = 14,
                        FontWeight = FontWeights.Bold,
                        Foreground = isCur ? CinemaTheme.DarkTextBrush : CinemaTheme.TextBrush
                    },
                    Width = 54,
                    Height = 40,
                    Margin = new Thickness(0, 0, 8, 8),
                    Background = isCur ? CinemaTheme.AccentBrush : CinemaTheme.GlassLightBrush,
                    BorderBrush = isCur ? CinemaTheme.AccentBrush : CinemaTheme.LineBrush,
                    BorderThickness = new Thickness(1),
                    ToolTip = lep.Name,
                    Cursor = Cursors.Hand,
                    Template = CinemaTheme.RoundedButtonTemplate(9)
                };
                btn.Click += delegate
                {
                    SaveProgressNow();
                    OpenMedia(_item, lep);
                };
                _episodeGrid.Children.Add(btn);
            }
        }

        /* ==================== SEEK / INPUT / LIFECYCLE ==================== */

        private double TimeFromMouseX(MouseEventArgs e)
        {
            double w = _seekHitArea.ActualWidth;
            if (w <= 0 || _lastDuration <= 0) return 0;
            double x = Math.Max(0, Math.Min(w, e.GetPosition(_seekHitArea).X));
            return (x / w) * _lastDuration;
        }

        private void OnSeekMouseDown(object sender, MouseButtonEventArgs e)
        {
            e.Handled = true;
            _isDraggingSeek = true;
            _seekHitArea.CaptureMouse();
            _dragSeekTime = TimeFromMouseX(e);
            UpdateSeekPreview(e);
        }

        private void OnSeekMouseMove(object sender, MouseEventArgs e)
        {
            if (_lastDuration <= 0) return;
            UpdateSeekPreview(e);
            if (_isDraggingSeek) _dragSeekTime = TimeFromMouseX(e);
        }

        private void UpdateSeekPreview(MouseEventArgs e)
        {
            double w = _seekHitArea.ActualWidth;
            if (w <= 0 || _lastDuration <= 0) return;
            double x = Math.Max(0, Math.Min(w, e.GetPosition(_seekHitArea).X));
            double t = (x / w) * _lastDuration;
            _seekTooltipText.Text = FmtTime(t);
            _seekTooltip.Margin = new Thickness(Math.Max(0, Math.Min(w - 58, x - 28)), -28, 0, 0);
            _seekTooltip.Visibility = Visibility.Visible;
        }

        private void OnSeekMouseUp(object sender, MouseButtonEventArgs e)
        {
            if (!_isDraggingSeek) return;
            e.Handled = true;
            _isDraggingSeek = false;
            _seekHitArea.ReleaseMouseCapture();
            double t = TimeFromMouseX(e);
            _mpv.SeekAbsolute(t);
            WakeUi();
        }

        private void OnRootMouseDown(object sender, MouseButtonEventArgs e)
        {
            // Ignore clicks inside bars or popups
            if (_topBar.IsMouseOver || _bottomBar.IsMouseOver || _popupContainer.IsMouseOver || _episodeDrawer.IsMouseOver || _errorOverlay.IsMouseOver)
                return;

            var now = DateTime.UtcNow;
            if ((now - _lastClickAt).TotalMilliseconds < 320)
            {
                _lastClickAt = DateTime.MinValue;
                if (_onToggleFullscreen != null) _onToggleFullscreen();
                UpdateFullscreenIcon();
                return;
            }
            _lastClickAt = now;
            TogglePlayPauseWithFeedback();
        }

        private void OnRootMouseWheel(object sender, MouseWheelEventArgs e)
        {
            double delta = e.Delta > 0 ? 5 : -5;
            _volSlider.Value = Math.Max(0, Math.Min(100, _volSlider.Value + delta));
            ShowVolumeHud();
            WakeUi();
        }

        private void OnOverlayKeyDown(object sender, KeyEventArgs e)
        {
            switch (e.Key)
            {
                case Key.Escape:
                    e.Handled = true;
                    if (!string.IsNullOrEmpty(_openPopup) || _episodeDrawerOpen) ClosePopups();
                    else if (_isFullscreen != null && _isFullscreen()) { _onToggleFullscreen(); UpdateFullscreenIcon(); }
                    else ClosePlayer();
                    break;
                case Key.Space:
                case Key.K:
                    e.Handled = true;
                    TogglePlayPauseWithFeedback();
                    break;
                case Key.Right:
                    e.Handled = true;
                    SeekWithFeedback(10);
                    break;
                case Key.Left:
                    e.Handled = true;
                    SeekWithFeedback(-10);
                    break;
                case Key.Up:
                    e.Handled = true;
                    _volSlider.Value = Math.Min(100, _volSlider.Value + 5);
                    ShowVolumeHud();
                    WakeUi();
                    break;
                case Key.Down:
                    e.Handled = true;
                    _volSlider.Value = Math.Max(0, _volSlider.Value - 5);
                    ShowVolumeHud();
                    WakeUi();
                    break;
                case Key.F:
                    e.Handled = true;
                    if (_onToggleFullscreen != null) _onToggleFullscreen();
                    UpdateFullscreenIcon();
                    break;
                case Key.M:
                    e.Handled = true;
                    _muted = !_muted;
                    _mpv.SetMute(_muted);
                    UpdateVolumeIcon();
                    ShowVolumeHud();
                    WakeUi();
                    break;
            }
        }

        private MediaFile GetAdjacentEpisode(int delta)
        {
            if (_item == null || _file == null || _item.Kind != "tv") return null;
            int idx = _item.Files.FindIndex(delegate(MediaFile f) { return f.Fid == _file.Fid; });
            if (idx < 0) return null;
            int nextIdx = idx + delta;
            return (nextIdx >= 0 && nextIdx < _item.Files.Count) ? _item.Files[nextIdx] : null;
        }

        private void PlayAdjacentEpisode(int delta)
        {
            var target = GetAdjacentEpisode(delta);
            if (target == null) return;
            SaveProgressNow();
            OpenMedia(_item, target);
        }

        public void SaveProgressNow()
        {
            if (_item == null || _file == null) return;
            double pos = _mpv.GetTimePos();
            double dur = _mpv.GetDuration();
            if (pos <= 0) pos = _lastTimePos;
            if (dur <= 0) dur = _lastDuration;
            if (dur > 20 && pos > 5)
            {
                _store.SaveProgress(_item.Id, _file.Fid, pos, dur);
            }
        }

        public void ClosePlayer()
        {
            _loadGeneration++;
            SaveProgressNow();
            _pollTimer.Stop();
            _hideTimer.Stop();
            _mpv.StopPlayback();
            ClosePopups();
            Hide();
            if (_onCloseRequested != null) _onCloseRequested();
        }

        private void WakeUi()
        {
            SetUiVisible(true);
            _hideTimer.Stop();
            _hideTimer.Start();
        }

        private void SetUiVisible(bool visible)
        {
            if (_uiVisible == visible) return;
            _uiVisible = visible;
            _topBar.IsHitTestVisible = visible;
            _bottomArea.IsHitTestVisible = visible;
            var dur = TimeSpan.FromMilliseconds(visible ? 240 : 320);
            var ease = visible ? _easeOut : _easeIn;

            _topBar.BeginAnimation(UIElement.OpacityProperty, new DoubleAnimation(visible ? 1.0 : 0.0, dur) { EasingFunction = ease });
            _topBarTx.BeginAnimation(TranslateTransform.YProperty, new DoubleAnimation(visible ? 0.0 : -18.0, dur) { EasingFunction = ease });

            _bottomArea.BeginAnimation(UIElement.OpacityProperty, new DoubleAnimation(visible ? 1.0 : 0.0, dur) { EasingFunction = ease });
            _bottomBarTx.BeginAnimation(TranslateTransform.YProperty, new DoubleAnimation(visible ? 0.0 : 22.0, dur) { EasingFunction = ease });

            Cursor = visible ? Cursors.Arrow : Cursors.None;
        }

        private void ShowLoading(string text)
        {
            _loadingText.Text = text;
            if (_loadingOverlay.Visibility != Visibility.Visible)
            {
                _loadingOverlay.Opacity = 0;
                _loadingOverlay.Visibility = Visibility.Visible;
                _loadingOverlay.BeginAnimation(UIElement.OpacityProperty, new DoubleAnimation(1.0, TimeSpan.FromMilliseconds(180)) { EasingFunction = _easeOut });
            }
        }

        private void HideLoading()
        {
            if (_loadingOverlay.Visibility == Visibility.Visible)
            {
                _loadingOverlay.Visibility = Visibility.Collapsed;
            }
        }

        private void ShowError(string msg)
        {
            _errorText.Text = msg;
            _errorOverlay.Visibility = Visibility.Visible;
            WakeUi();
        }

        private void ShowToast(string msg)
        {
            _toastText.Text = msg;
            _toastPill.BeginAnimation(UIElement.OpacityProperty, new DoubleAnimation(1.0, TimeSpan.FromMilliseconds(180)) { EasingFunction = _easeOut });
            _toastTx.BeginAnimation(TranslateTransform.YProperty, new DoubleAnimation(0.0, TimeSpan.FromMilliseconds(200)) { EasingFunction = _easeOut });
            _toastTimer.Stop();
            _toastTimer.Start();
        }

        private static string FmtTime(double seconds)
        {
            int total = Math.Max(0, (int)Math.Floor(seconds));
            int h = total / 3600;
            int m = (total % 3600) / 60;
            int s = total % 60;
            if (h > 0) return string.Format("{0}:{1:00}:{2:00}", h, m, s);
            return string.Format("{0:00}:{1:00}", m, s);
        }
    }
}
