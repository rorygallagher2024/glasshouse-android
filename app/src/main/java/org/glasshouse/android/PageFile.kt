package org.glasshouse.android

/**
 * A file the dashboard made for the person to keep: a backup, a log, picture
 * settings or a screenshot.
 */
class PageFile(name: String, type: String, val bytes: ByteArray) {

    /** The page's name for it, without anything a file name can't hold. */
    val name: String = name.replace(UNSAFE, "-").trim().trimStart('.').ifEmpty { "glasshouse" }

    /** "text/plain;charset=utf-8" as "text/plain", which is all the save screen takes. */
    val type: String = type.substringBefore(';').trim().lowercase()
        .takeIf { TYPE.matches(it) } ?: "application/octet-stream"

    companion object {
        private val UNSAFE = Regex("[\\\\/:*?\"<>|\\p{Cntrl}]+")
        private val TYPE = Regex("[a-z0-9.+-]+/[a-z0-9.+-]+")

        /**
         * A page saves a file by clicking a download link to a blob it holds,
         * which a WebView ignores. This takes that click and hands the file to
         * the app instead. The page may drop the blob's address as soon as it
         * has clicked, so the blob is kept from when the address was made, and
         * let go when the page lets go of it.
         */
        val WATCH_DOWNLOADS = """
            (function () {
              if (window.__glasshouseFiles) return;
              var files = window.__glasshouseFiles = {};
              var create = URL.createObjectURL, revoke = URL.revokeObjectURL;
              URL.createObjectURL = function (blob) {
                var url = create.call(URL, blob);
                if (blob instanceof Blob) files[url] = blob;
                return url;
              };
              URL.revokeObjectURL = function (url) {
                delete files[url];
                return revoke.call(URL, url);
              };
              document.addEventListener('click', function (e) {
                var link = e.target && e.target.closest && e.target.closest('a[download]');
                var blob = link && files[link.href];
                if (!blob) return;
                e.preventDefault();
                var name = link.download, reader = new FileReader();
                reader.onload = function () {
                  var data = String(reader.result);
                  GlasshouseApp.saveFile(name, blob.type, data.slice(data.indexOf(',') + 1));
                };
                reader.readAsDataURL(blob);
              }, true);
            })();
        """.trimIndent()
    }
}
