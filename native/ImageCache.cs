using System;
using System.Collections.Generic;
using System.IO;
using System.Threading.Tasks;
using System.Windows.Controls;
using System.Windows.Media;
using System.Windows.Media.Imaging;

namespace QuarkBoxNative
{
    public static class ImageCache
    {
        private static readonly Dictionary<string, BitmapImage> Cache = new Dictionary<string, BitmapImage>(StringComparer.OrdinalIgnoreCase);
        private static readonly object LockObj = new object();

        public static BitmapImage LoadLocal(string path, int decodeWidth = 360)
        {
            if (string.IsNullOrEmpty(path) || !File.Exists(path)) return null;
            string key = path + "@" + decodeWidth;
            lock (LockObj)
            {
                BitmapImage cached;
                if (Cache.TryGetValue(key, out cached)) return cached;
            }
            try
            {
                var bi = new BitmapImage();
                bi.BeginInit();
                bi.CacheOption = BitmapCacheOption.OnLoad;
                bi.CreateOptions = BitmapCreateOptions.IgnoreColorProfile;
                if (decodeWidth > 0) bi.DecodePixelWidth = decodeWidth;
                bi.UriSource = new Uri(path, UriKind.Absolute);
                bi.EndInit();
                bi.Freeze();
                lock (LockObj)
                {
                    if (Cache.Count > 240) Cache.Clear();
                    Cache[key] = bi;
                }
                return bi;
            }
            catch
            {
                return null;
            }
        }

        public static void LoadCoverInto(Image target, MediaItem item, AppStore store, MetadataService meta, int decodeWidth = 360)
        {
            if (target == null || item == null) return;
            string local = store.ResolveCoverLocalPath(item);
            if (!string.IsNullOrEmpty(local))
            {
                var img = LoadLocal(local, decodeWidth);
                if (img != null)
                {
                    target.Source = img;
                    return;
                }
            }
            string remote = item.CoverRemote;
            if (string.IsNullOrEmpty(remote) && item.Meta != null) remote = item.Meta.CoverRemote;
            if (string.IsNullOrEmpty(remote)) return;

            string id = item.Meta != null && !string.IsNullOrEmpty(item.Meta.DoubanId) ? item.Meta.DoubanId : item.Id;
            Task.Run(async delegate
            {
                string saved = await meta.DownloadCoverAsync(id, remote).ConfigureAwait(false);
                if (string.IsNullOrEmpty(saved)) return;
                var bmp = LoadLocal(saved, decodeWidth);
                if (bmp == null) return;
                target.Dispatcher.BeginInvoke(new Action(delegate
                {
                    target.Source = bmp;
                }));
            });
        }

        public static void LoadRemoteUrlInto(Image target, string url, AppStore store, MetadataService meta, int decodeWidth = 180)
        {
            if (target == null || string.IsNullOrEmpty(url)) return;
            string key = AppStore.Sha1Short(url, 16);
            string local = Path.Combine(store.CoverDir, key + ".jpg");
            if (File.Exists(local))
            {
                var cached = LoadLocal(local, decodeWidth);
                if (cached != null) { target.Source = cached; return; }
            }
            Task.Run(async delegate
            {
                string saved = await meta.DownloadCoverAsync(key, url).ConfigureAwait(false);
                if (string.IsNullOrEmpty(saved)) return;
                var bmp = LoadLocal(saved, decodeWidth);
                if (bmp == null) return;
                target.Dispatcher.BeginInvoke(new Action(delegate { target.Source = bmp; }));
            });
        }

        public static Brush FallbackPosterBrush(string title)
        {
            Color[][] pairs = new Color[][]
            {
                new[] { Color.FromRgb(29, 36, 59), Color.FromRgb(10, 13, 22) },
                new[] { Color.FromRgb(37, 27, 50), Color.FromRgb(11, 10, 20) },
                new[] { Color.FromRgb(18, 43, 51), Color.FromRgb(8, 14, 20) },
                new[] { Color.FromRgb(46, 31, 24), Color.FromRgb(14, 11, 10) },
                new[] { Color.FromRgb(28, 42, 30), Color.FromRgb(10, 14, 11) },
                new[] { Color.FromRgb(41, 25, 38), Color.FromRgb(14, 10, 16) }
            };
            int h = 0;
            foreach (char ch in (title ?? "")) h = (h * 31 + ch) % 9973;
            var p = pairs[Math.Abs(h) % pairs.Length];
            var b = new LinearGradientBrush(p[0], p[1], 135);
            b.Freeze();
            return b;
        }
    }
}
