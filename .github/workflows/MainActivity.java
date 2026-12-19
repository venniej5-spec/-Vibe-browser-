package com.vibe.browser;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.app.DownloadManager;
import android.content.ActivityNotFoundException;
import android.content.ClipData;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.net.Uri;
import android.net.http.SslError;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.animation.DecelerateInterpolator;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.webkit.CookieManager;
import android.webkit.MimeTypeMap;
import android.webkit.SslErrorHandler;
import android.webkit.URLUtil;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebStorage;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.webkit.WebViewDatabase;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import java.text.DateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Vibe's single-screen browser shell. It uses Android's system WebView for rendering and native
 * views for the Edge-style address bar, toolbar, sheets, home page and tab switcher.
 */
public class MainActivity extends Activity {

    private static final int REQ_FILE_CHOOSER = 4101;
    private static final int REQ_STORAGE_PERMISSION = 4102;
    private static final Pattern SCHEME_PATTERN = Pattern.compile("^[a-zA-Z][a-zA-Z0-9+.-]*://.*");
    private static final Pattern IPV4_PATTERN = Pattern.compile("^\\d{1,3}(\\.\\d{1,3}){3}(:\\d+)?(/.*)?$");

    private FrameLayout root;
    private FrameLayout webContainer;
    private FrameLayout overlayRoot;
    private LinearLayout addressBar;
    private EditText etAddress;
    private ImageView ivSecurity;
    private ImageButton btnRefresh;
    private ImageButton btnBack;
    private ImageButton btnForward;
    private ImageButton btnMenu;
    private FrameLayout btnProfile;
    private FrameLayout btnTabs;
    private TextView tvTabCount;
    private ProgressBar progressBar;
    private HomeView homeView;

    private BrowserStore store;
    private final List<BrowserTab> tabs = new ArrayList<>();
    private BrowserTab currentTab;
    private boolean overlayVisible = false;
    private String mobileUserAgent;
    private String desktopUserAgent;

    private ValueCallback<Uri[]> filePathCallback;
    private PendingDownload pendingDownload;

    private static final class PendingDownload {
        final String url;
        final String userAgent;
        final String contentDisposition;
        final String mimeType;

        PendingDownload(String url, String userAgent, String contentDisposition, String mimeType) {
            this.url = url;
            this.userAgent = userAgent;
            this.contentDisposition = contentDisposition;
            this.mimeType = mimeType;
        }
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Ui.init(this);
        setContentView(R.layout.activity_main);

        store = new BrowserStore(this);
        setupUserAgents();
        bindViews();
        configureSystemBars();
        wireControls();
        setupFileAndDownloadSupport();

        homeView = new HomeView(this, new HomeView.Listener() {
            @Override
            public void onSearch(String query) {
                if (currentTab == null) {
                    return;
                }
                loadUrlInCurrentTab(normalizeInput(query));
            }

            @Override
            public void onQuickLink(String url) {
                loadUrlInCurrentTab(url);
            }
        }, store.engineName());
        FrameLayout content = findViewById(R.id.content_frame);
        content.addView(homeView, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        CookieManager cookieManager = CookieManager.getInstance();
        cookieManager.setAcceptCookie(true);

        addNewTab(true);
    }

    private void setupUserAgents() {
        mobileUserAgent = WebSettings.getDefaultUserAgent(this) + " Vibe/1.0.0";
        desktopUserAgent = mobileUserAgent
                .replaceAll("\\(Linux; Android [^)]*\\)", "(X11; Linux x86_64)")
                .replace(" Mobile", "")
                .replace("Mobile ", "");
    }

    private void bindViews() {
        root = findViewById(R.id.root);
        webContainer = findViewById(R.id.web_container);
        overlayRoot = findViewById(R.id.overlay_root);
        addressBar = findViewById(R.id.address_bar);
        etAddress = findViewById(R.id.et_address);
        ivSecurity = findViewById(R.id.iv_security);
        btnRefresh = findViewById(R.id.btn_refresh);
        btnBack = findViewById(R.id.btn_back);
        btnForward = findViewById(R.id.btn_forward);
        btnMenu = findViewById(R.id.btn_menu);
        btnProfile = findViewById(R.id.btn_profile);
        btnTabs = findViewById(R.id.btn_tabs);
        tvTabCount = findViewById(R.id.tv_tab_count);
        progressBar = findViewById(R.id.progress_bar);
    }

    @SuppressWarnings("deprecation")
    private void configureSystemBars() {
        Window window = getWindow();
        window.setStatusBarColor(Color.TRANSPARENT);
        window.setNavigationBarColor(Color.TRANSPARENT);
        window.setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
                | android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_HIDDEN);

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            window.setDecorFitsSystemWindows(false);
            WindowInsetsController controller = window.getInsetsController();
            if (controller != null) {
                int appearance = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
                        | WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;
                controller.setSystemBarsAppearance(appearance, appearance);
            }
        } else {
            int flags = View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR
                    | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
                    | View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                    | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                    | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION;
            window.getDecorView().setSystemUiVisibility(flags);
        }

        root.setOnApplyWindowInsetsListener((view, insets) -> {
            int left;
            int top;
            int right;
            int bottom;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                android.graphics.Insets bars = insets.getInsets(
                        WindowInsets.Type.systemBars()
                                | WindowInsets.Type.displayCutout()
                                | WindowInsets.Type.ime());
                left = bars.left;
                top = bars.top;
                right = bars.right;
                bottom = bars.bottom;
            } else {
                left = insets.getSystemWindowInsetLeft();
                top = insets.getSystemWindowInsetTop();
                right = insets.getSystemWindowInsetRight();
                bottom = insets.getSystemWindowInsetBottom();
            }
            view.setPadding(left, top, right, bottom);
            return insets;
        });
        root.requestApplyInsets();
    }

    private void wireControls() {
        btnProfile.setOnClickListener(view -> showMenuSheet());
        btnMenu.setOnClickListener(view -> showMenuSheet());
        btnTabs.setOnClickListener(view -> showTabSwitcher());
        btnBack.setOnClickListener(view -> {
            if (currentTab != null && !currentTab.isHome && currentTab.webView.canGoBack()) {
                leaveErrorState(currentTab);
                currentTab.webView.goBack();
            }
        });
        btnForward.setOnClickListener(view -> {
            if (currentTab != null && !currentTab.isHome && currentTab.webView.canGoForward()) {
                leaveErrorState(currentTab);
                currentTab.webView.goForward();
            }
        });
        btnRefresh.setOnClickListener(view -> {
            if (currentTab == null || currentTab.isHome) {
                return;
            }
            if (currentTab.showingErrorPage && currentTab.url != null && !currentTab.url.isEmpty()) {
                // Reloading the offline error page would just show it again, so retry the real URL.
                loadUrlInCurrentTab(currentTab.url);
            } else {
                currentTab.webView.reload();
            }
        });

        etAddress.setOnEditorActionListener((view, actionId, event) -> {
            boolean isGo = actionId == EditorInfo.IME_ACTION_GO
                    || actionId == EditorInfo.IME_ACTION_DONE
                    || actionId == EditorInfo.IME_ACTION_SEARCH;
            boolean isEnter = event != null && event.getKeyCode() == KeyEvent.KEYCODE_ENTER
                    && event.getAction() == KeyEvent.ACTION_DOWN;
            if (isGo || isEnter) {
                submitAddress();
                return true;
            }
            return false;
        });
        etAddress.setOnFocusChangeListener((view, hasFocus) -> {
            if (hasFocus) {
                if (currentTab != null && !currentTab.isHome) {
                    etAddress.setText(currentTab.url);
                    etAddress.selectAll();
                }
                ivSecurity.setImageResource(R.drawable.ic_search);
                ivSecurity.setColorFilter(Ui.SECONDARY);
            } else {
                renderAddressBar();
            }
        });
        addressBar.setOnClickListener(view -> etAddress.requestFocus());
    }

    private void setupFileAndDownloadSupport() {
        CookieManager cookieManager = CookieManager.getInstance();
        cookieManager.setAcceptCookie(true);
    }

    // ---------------------------------------------------------------------------------------------
    // Tabs and WebView lifecycle
    // ---------------------------------------------------------------------------------------------

    private WebView createConfiguredWebView() {
        WebView webView = new WebView(this);
        webView.setBackgroundColor(Color.WHITE);
        webView.setOverScrollMode(View.OVER_SCROLL_IF_CONTENT_SCROLLS);
        webView.setVerticalScrollBarEnabled(true);
        webView.setHorizontalScrollBarEnabled(false);

        WebSettings settings = webView.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(true);
        settings.setDatabaseEnabled(true);
        settings.setJavaScriptCanOpenWindowsAutomatically(false);
        settings.setSupportMultipleWindows(false);
        settings.setLoadsImagesAutomatically(true);
        settings.setBuiltInZoomControls(true);
        settings.setDisplayZoomControls(false);
        settings.setSupportZoom(true);
        settings.setUseWideViewPort(true);
        settings.setLoadWithOverviewMode(true);
        settings.setMixedContentMode(WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE);
        settings.setAllowFileAccess(false);
        settings.setAllowContentAccess(true);
        settings.setGeolocationEnabled(false);
        settings.setMediaPlaybackRequiresUserGesture(true);
        settings.setCacheMode(WebSettings.LOAD_DEFAULT);
        settings.setUserAgentString(store.isDesktopMode() ? desktopUserAgent : mobileUserAgent);

        CookieManager.getInstance().setAcceptCookie(true);
        CookieManager.getInstance().setAcceptThirdPartyCookies(webView, true);

        webView.setWebViewClient(new VibeWebViewClient());
        webView.setWebChromeClient(new VibeChromeClient());
        webView.setDownloadListener((url, userAgent, contentDisposition, mimetype, contentLength) ->
                handleDownload(url, userAgent, contentDisposition, mimetype));
        return webView;
    }

    private void addNewTab(boolean select) {
        BrowserTab tab = new BrowserTab(createConfiguredWebView());
        tab.webView.setTag(tab);
        tabs.add(tab);
        webContainer.addView(tab.webView, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        tab.webView.setVisibility(View.GONE);
        if (select) {
            selectTab(tabs.size() - 1);
        } else {
            updateTabCount();
        }
    }

    private void selectTab(int index) {
        if (index < 0 || index >= tabs.size()) {
            return;
        }
        BrowserTab next = tabs.get(index);
        if (next == currentTab) {
            if (next.isHome) {
                homeView.setVisibility(View.VISIBLE);
            } else {
                homeView.setVisibility(View.GONE);
                next.webView.setVisibility(View.VISIBLE);
            }
            renderAddressBar();
            updateNavigationState();
            updateTabCount();
            return;
        }

        BrowserTab previous = currentTab;
        if (previous != null) {
            if (!previous.isHome) {
                previous.webView.onPause();
            }
            previous.webView.setVisibility(View.GONE);
        }
        if (etAddress.hasFocus()) {
            etAddress.clearFocus();
        }

        currentTab = next;
        for (BrowserTab tab : tabs) {
            boolean visible = tab == next && !next.isHome;
            tab.webView.setVisibility(visible ? View.VISIBLE : View.GONE);
        }

        if (next.isHome) {
            homeView.setVisibility(View.VISIBLE);
            next.webView.onPause();
        } else {
            homeView.clearInputFocus();
            homeView.setVisibility(View.GONE);
            next.webView.setVisibility(View.VISIBLE);
            next.webView.onResume();
        }

        progressBar.setVisibility(next.loading && !next.isHome ? View.VISIBLE : View.INVISIBLE);
        renderAddressBar();
        updateNavigationState();
        updateTabCount();
    }

    private void closeTab(int index) {
        if (index < 0 || index >= tabs.size()) {
            return;
        }
        BrowserTab closing = tabs.remove(index);
        boolean wasCurrent = closing == currentTab;
        closing.destroyed = true;
        closing.webView.setTag(null);
        closing.webView.stopLoading();
        webContainer.removeView(closing.webView);
        closing.webView.destroy();

        if (tabs.isEmpty()) {
            currentTab = null;
            addNewTab(true);
            return;
        }

        if (wasCurrent) {
            currentTab = null;
            selectTab(Math.min(index, tabs.size() - 1));
        } else {
            updateTabCount();
        }
    }

    private void openNewTabAndFocusHome() {
        for (int i = 0; i < tabs.size(); i++) {
            if (tabs.get(i).isHome) {
                if (tabs.get(i) != currentTab) {
                    selectTab(i);
                }
                homeView.focusSearchField();
                return;
            }
        }
        addNewTab(true);
        homeView.focusSearchField();
    }

    private void loadUrlInCurrentTab(String url) {
        if (currentTab == null || url == null || url.isEmpty()) {
            return;
        }
        BrowserTab tab = currentTab;
        homeView.clearInputFocus();
        if (etAddress.hasFocus()) {
            etAddress.clearFocus();
        }

        tab.isHome = false;
        tab.hasError = false;
        tab.showingErrorPage = false;
        tab.loading = true;
        tab.url = url;
        tab.title = Ui.hostOf(url);

        homeView.setVisibility(View.GONE);
        for (BrowserTab other : tabs) {
            other.webView.setVisibility(other == tab ? View.VISIBLE : View.GONE);
        }
        tab.webView.setVisibility(View.VISIBLE);
        tab.webView.onResume();
        tab.webView.loadUrl(url);

        progressBar.setProgress(0);
        progressBar.setVisibility(View.VISIBLE);
        renderAddressBar();
        updateNavigationState();
        updateTabCount();
    }

    private void updateTabCount() {
        int count = tabs.size();
        tvTabCount.setText(count > 99 ? "99+" : String.valueOf(Math.max(1, count)));
    }

    private void updateNavigationState() {
        boolean isHome = currentTab == null || currentTab.isHome;
        boolean canGoBack = !isHome && currentTab.webView.canGoBack();
        boolean canGoForward = !isHome && currentTab.webView.canGoForward();
        setControlEnabled(btnBack, canGoBack);
        setControlEnabled(btnForward, canGoForward);
        setControlEnabled(btnRefresh, !isHome);
    }

    /** Clears the offline-error state so the next navigation (back, forward) is tracked normally. */
    private void leaveErrorState(BrowserTab tab) {
        tab.showingErrorPage = false;
        tab.hasError = false;
    }

    private void setControlEnabled(View view, boolean enabled) {
        view.setEnabled(enabled);
        view.setAlpha(enabled ? 1f : 0.28f);
    }

    @Override
    public void onBackPressed() {
        if (overlayVisible) {
            dismissOverlay();
            return;
        }
        if (currentTab != null && !currentTab.isHome && currentTab.webView.canGoBack()) {
            leaveErrorState(currentTab);
            currentTab.webView.goBack();
            return;
        }
        super.onBackPressed();
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (currentTab != null && !currentTab.isHome) {
            currentTab.webView.onResume();
        }
    }

    @Override
    protected void onPause() {
        if (currentTab != null && !currentTab.isHome) {
            currentTab.webView.onPause();
        }
        CookieManager.getInstance().flush();
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        for (BrowserTab tab : tabs) {
            tab.destroyed = true;
            tab.webView.setTag(null);
            tab.webView.stopLoading();
            webContainer.removeView(tab.webView);
            tab.webView.destroy();
        }
        tabs.clear();
        currentTab = null;
        super.onDestroy();
    }

    @Override
    public void onConfigurationChanged(Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        if (overlayVisible) {
            dismissOverlay();
        }
        root.requestApplyInsets();
    }

    // ---------------------------------------------------------------------------------------------
    // Address bar / search
    // ---------------------------------------------------------------------------------------------

    private void submitAddress() {
        if (currentTab == null) {
            return;
        }
        String input = etAddress.getText().toString().trim();
        if (input.isEmpty()) {
            etAddress.clearFocus();
            if (currentTab.isHome) {
                homeView.focusSearchField();
            }
            return;
        }
        String url = normalizeInput(input);
        loadUrlInCurrentTab(url);
        etAddress.clearFocus();
        hideKeyboard(etAddress);
    }

    private String normalizeInput(String rawInput) {
        String input = rawInput.trim();
        if (SCHEME_PATTERN.matcher(input).matches()) {
            return input;
        }
        if (looksLikeUrl(input)) {
            return (isLocalAddress(input) ? "http://" : "https://") + input;
        }
        return store.searchUrl(input);
    }

    private boolean looksLikeUrl(String input) {
        if (input.contains(" ")) {
            return false;
        }
        String lower = input.toLowerCase(Locale.ROOT);
        if (lower.equals("localhost") || lower.startsWith("localhost:")
                || lower.startsWith("localhost/") || lower.startsWith("127.0.0.1")) {
            return true;
        }
        if (IPV4_PATTERN.matcher(lower).matches()) {
            return true;
        }
        int colon = input.indexOf(':');
        String host = colon > 0 && input.indexOf('/') > colon ? input.substring(0, colon) : input;
        int slash = host.indexOf('/');
        if (slash >= 0) {
            host = host.substring(0, slash);
        }
        int dot = host.indexOf('.');
        return dot > 0 && dot < host.length() - 1;
    }

    private boolean isLocalAddress(String input) {
        String lower = input.toLowerCase(Locale.ROOT);
        return lower.equals("localhost") || lower.startsWith("localhost:")
                || lower.startsWith("localhost/") || IPV4_PATTERN.matcher(lower).matches();
    }

    private void renderAddressBar() {
        if (currentTab == null) {
            return;
        }
        if (etAddress.hasFocus()) {
            etAddress.setText(currentTab.isHome ? "" : currentTab.url);
            ivSecurity.setImageResource(R.drawable.ic_search);
            ivSecurity.setColorFilter(Ui.SECONDARY);
            return;
        }
        if (currentTab.isHome) {
            etAddress.setText("");
            ivSecurity.setImageResource(R.drawable.ic_search);
            ivSecurity.setColorFilter(Ui.SECONDARY);
            return;
        }

        etAddress.setText(displayUrl(currentTab.url));
        String lower = currentTab.url == null ? "" : currentTab.url.toLowerCase(Locale.ROOT);
        if (lower.startsWith("https://")) {
            ivSecurity.setImageResource(R.drawable.ic_lock);
            ivSecurity.setColorFilter(Ui.SECONDARY);
        } else {
            ivSecurity.setImageResource(R.drawable.ic_globe);
            ivSecurity.setColorFilter(0xFFB26A00);
        }
    }

    private String displayUrl(String url) {
        if (url == null) {
            return "";
        }
        String value = url;
        if (value.startsWith("https://")) {
            value = value.substring("https://".length());
        } else if (value.startsWith("http://")) {
            value = value.substring("http://".length());
        }
        while (value.endsWith("/")) {
            value = value.substring(0, value.length() - 1);
        }
        return value;
    }

    private void hideKeyboard(View view) {
        InputMethodManager imm = (InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE);
        if (imm != null) {
            imm.hideSoftInputFromWindow(view.getWindowToken(), 0);
        }
    }

    // ---------------------------------------------------------------------------------------------
    // WebView clients
    // ---------------------------------------------------------------------------------------------

    private final class VibeWebViewClient extends WebViewClient {

        @Override
        public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
            Uri uri = request.getUrl();
            if (uri == null) {
                return false;
            }
            String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
            if (scheme.equals("data") || scheme.equals("blob") || scheme.equals("javascript")) {
                return false;
            }
            if (scheme.equals("http") || scheme.equals("https") || scheme.equals("about")) {
                BrowserTab tab = (BrowserTab) view.getTag();
                if (tab != null && request.isForMainFrame() && tab.showingErrorPage) {
                    // A link inside the offline error page (for example "Try again") starts a
                    // real navigation again, so leave the error state before it loads.
                    tab.showingErrorPage = false;
                    tab.hasError = false;
                    tab.loading = true;
                    tab.url = uri.toString();
                }
                return false;
            }
            openExternalLink(uri.toString(), "No app can open this link.");
            return true;
        }

        @Override
        public void onPageStarted(WebView view, String url, Bitmap favicon) {
            BrowserTab tab = (BrowserTab) view.getTag();
            if (tab == null || tab.destroyed) {
                return;
            }
            if (tab.showingErrorPage) {
                return;
            }
            if (url != null && !url.startsWith("about:")) {
                tab.url = url;
                tab.isHome = false;
                tab.hasError = false;
                tab.loading = true;
                if (tab == currentTab) {
                    tab.title = Ui.hostOf(url);
                    renderAddressBar();
                    updateNavigationState();
                    progressBar.setVisibility(View.VISIBLE);
                    progressBar.setProgress(0);
                }
            }
        }

        @Override
        public void onPageFinished(WebView view, String url) {
            BrowserTab tab = (BrowserTab) view.getTag();
            if (tab == null || tab.destroyed) {
                return;
            }
            tab.loading = false;

            if (tab.showingErrorPage) {
                if (tab == currentTab) {
                    progressBar.setVisibility(View.INVISIBLE);
                    renderAddressBar();
                    updateNavigationState();
                }
                return;
            }

            if (url != null && !url.startsWith("about:")) {
                tab.url = url;
                tab.isHome = false;
                tab.hasError = false;
            }
            if (tab == currentTab) {
                progressBar.setVisibility(View.INVISIBLE);
                renderAddressBar();
                updateNavigationState();
            }
            if (url != null && (url.startsWith("http://") || url.startsWith("https://"))) {
                store.addHistory(tab.displayTitle(), url);
            }
        }

        @Override
        public void onReceivedError(WebView view, WebResourceRequest request,
                                    WebResourceError error) {
            BrowserTab tab = (BrowserTab) view.getTag();
            if (tab == null || tab.destroyed || !request.isForMainFrame()) {
                return;
            }
            tab.hasError = true;
            tab.loading = false;
            tab.title = "Can't reach this page";
            tab.showingErrorPage = true;

            String failingUrl = request.getUrl() == null ? tab.url : request.getUrl().toString();
            boolean webUrl = failingUrl != null
                    && (failingUrl.startsWith("http://") || failingUrl.startsWith("https://"));
            String html = buildErrorPage(error.getErrorCode(), error.getDescription(), failingUrl);
            view.loadDataWithBaseURL(webUrl ? failingUrl : null, html, "text/html", "utf-8",
                    webUrl ? failingUrl : null);

            if (tab == currentTab) {
                progressBar.setVisibility(View.INVISIBLE);
                renderAddressBar();
                updateNavigationState();
            }
        }

        @Override
        public void onReceivedSslError(WebView view, SslErrorHandler handler, SslError error) {
            handler.cancel();
            BrowserTab tab = (BrowserTab) view.getTag();
            if (tab == currentTab) {
                toast("Vibe blocked an insecure connection.");
                updateNavigationState();
            }
        }

        @Override
        public void doUpdateVisitedHistory(WebView view, String url, boolean isReload) {
            BrowserTab tab = (BrowserTab) view.getTag();
            if (tab == null || tab.destroyed || tab.showingErrorPage) {
                return;
            }
            if (url != null && (url.startsWith("http://") || url.startsWith("https://"))) {
                tab.url = url;
                if (tab == currentTab) {
                    renderAddressBar();
                    updateNavigationState();
                }
            }
        }
    }

    private final class VibeChromeClient extends WebChromeClient {

        @Override
        public void onProgressChanged(WebView view, int newProgress) {
            BrowserTab tab = (BrowserTab) view.getTag();
            if (tab == null || tab != currentTab || tab.isHome || tab.showingErrorPage) {
                return;
            }
            if (newProgress >= 100) {
                progressBar.setVisibility(View.INVISIBLE);
            } else {
                progressBar.setVisibility(View.VISIBLE);
                progressBar.setProgress(newProgress);
            }
        }

        @Override
        public void onReceivedTitle(WebView view, String title) {
            BrowserTab tab = (BrowserTab) view.getTag();
            if (tab == null || tab.destroyed || tab.showingErrorPage) {
                return;
            }
            if (title != null && !title.trim().isEmpty()) {
                tab.title = title;
            }
        }

        @Override
        public boolean onShowFileChooser(WebView webView,
                                         ValueCallback<Uri[]> filePathCallback,
                                         FileChooserParams fileChooserParams) {
            if (MainActivity.this.filePathCallback != null) {
                MainActivity.this.filePathCallback.onReceiveValue(null);
            }
            MainActivity.this.filePathCallback = filePathCallback;
            try {
                Intent intent = fileChooserParams.createIntent();
                startActivityForResult(Intent.createChooser(intent, "Choose a file"),
                        REQ_FILE_CHOOSER);
                return true;
            } catch (Exception exception) {
                MainActivity.this.filePathCallback = null;
                filePathCallback.onReceiveValue(null);
                toast("No file picker is available.");
                return false;
            }
        }
    }

    private String buildErrorPage(int errorCode, CharSequence description, String failingUrl) {
        String detail = description == null ? "The page could not be loaded." : description.toString();
        String safeUrl = TextUtils.htmlEncode(failingUrl == null ? "" : failingUrl);
        String safeDetail = TextUtils.htmlEncode(detail);
        return "<!doctype html><html><head><meta charset=\"utf-8\">"
                + "<meta name=\"viewport\" content=\"width=device-width,initial-scale=1\">"
                + "<style>"
                + "*{box-sizing:border-box}html,body{margin:0;min-height:100%;background:#F1F5FA;"
                + "color:#141923;font-family:-apple-system,'Segoe UI',Roboto,sans-serif}"
                + "body{padding:56px 26px;display:flex;align-items:flex-start;justify-content:center}"
                + ".card{width:100%;max-width:520px}"
                + ".mark{width:56px;height:56px;border-radius:50%;background:#E7F1FB;color:#0F6CBD;"
                + "font-size:30px;font-weight:700;display:flex;align-items:center;justify-content:center}"
                + "h1{font-size:28px;letter-spacing:-.02em;margin:22px 0 10px;line-height:1.15}"
                + ".url{display:inline-block;background:#E4EBF3;border-radius:8px;padding:6px 10px;"
                + "font-size:13px;color:#465064;word-break:break-all;margin:0 0 14px}"
                + "p{font-size:15px;line-height:1.5;color:#5B6474;margin:0 0 20px}"
                + "a.retry{display:inline-block;background:#0F6CBD;color:#fff;text-decoration:none;"
                + "font-weight:600;font-size:15px;padding:12px 24px;border-radius:24px}"
                + ".hint{font-size:13px;color:#8A94A6;margin-top:26px}"
                + "</style></head><body><div class=\"card\">"
                + "<div class=\"mark\">!</div>"
                + "<h1>Can't reach this page</h1>"
                + "<div class=\"url\">" + safeUrl + "</div>"
                + "<p>" + safeDetail + " <span style=\"white-space:nowrap\">(error "
                + errorCode + ")</span></p>"
                + "<a class=\"retry\" href=\"" + safeUrl + "\">Try again</a>"
                + "<p class=\"hint\">Check your connection and the address, then try again.</p>"
                + "</div></body></html>";
    }

    private void openExternalLink(String url, String fallbackMessage) {
        try {
            Intent intent = new Intent(Intent.ACTION_VIEW, Uri.parse(url));
            startActivity(intent);
        } catch (ActivityNotFoundException | SecurityException exception) {
            toast(fallbackMessage);
        }
    }

    // ---------------------------------------------------------------------------------------------
    // Downloads and file uploads
    // ---------------------------------------------------------------------------------------------

    private void handleDownload(String url, String userAgent, String contentDisposition,
                                String mimetype) {
        if (url == null || url.isEmpty()) {
            return;
        }
        if (!url.startsWith("http://") && !url.startsWith("https://")) {
            toast("This type of download isn't supported yet.");
            return;
        }
        if (Build.VERSION.SDK_INT <= Build.VERSION_CODES.P
                && checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE)
                != PackageManager.PERMISSION_GRANTED) {
            pendingDownload = new PendingDownload(url, userAgent, contentDisposition, mimetype);
            requestPermissions(new String[]{Manifest.permission.WRITE_EXTERNAL_STORAGE},
                    REQ_STORAGE_PERMISSION);
            return;
        }
        enqueueDownload(url, userAgent, contentDisposition, mimetype);
    }

    private void enqueueDownload(String url, String userAgent, String contentDisposition,
                                 String mimetype) {
        try {
            String fileName = URLUtil.guessFileName(url, contentDisposition, mimetype);
            String resolvedMime = mimetype;
            if (resolvedMime == null || resolvedMime.trim().isEmpty()
                    || "application/octet-stream".equalsIgnoreCase(resolvedMime)) {
                String extension = MimeTypeMap.getFileExtensionFromUrl(url);
                if (extension != null && !extension.isEmpty()) {
                    String guessed = MimeTypeMap.getSingleton()
                            .getMimeTypeFromExtension(extension.toLowerCase(Locale.ROOT));
                    if (guessed != null) {
                        resolvedMime = guessed;
                    }
                }
            }

            DownloadManager.Request request = new DownloadManager.Request(Uri.parse(url));
            if (resolvedMime != null && !resolvedMime.trim().isEmpty()) {
                request.setMimeType(resolvedMime);
            }
            if (userAgent != null && !userAgent.isEmpty()) {
                request.addRequestHeader("User-Agent", userAgent);
            }
            String cookies = CookieManager.getInstance().getCookie(url);
            if (cookies != null && !cookies.isEmpty()) {
                request.addRequestHeader("Cookie", cookies);
            }
            request.setTitle(fileName);
            request.setDescription("Downloading with Vibe");
            request.setNotificationVisibility(
                    DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED);
            request.setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, fileName);
            request.setAllowedOverMetered(true);
            request.setAllowedOverRoaming(true);

            DownloadManager manager = (DownloadManager) getSystemService(DOWNLOAD_SERVICE);
            if (manager == null) {
                toast("Downloads are unavailable on this device.");
                return;
            }
            manager.enqueue(request);
            toast("Download started: " + fileName);
        } catch (Exception exception) {
            toast("Couldn't start the download.");
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions,
                                           int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == REQ_STORAGE_PERMISSION) {
            PendingDownload download = pendingDownload;
            pendingDownload = null;
            if (download != null && grantResults.length > 0
                    && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
                enqueueDownload(download.url, download.userAgent,
                        download.contentDisposition, download.mimeType);
            } else if (download != null) {
                toast("Storage permission is needed to save downloads.");
            }
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        if (requestCode == REQ_FILE_CHOOSER) {
            Uri[] results = null;
            if (resultCode == RESULT_OK && data != null) {
                ClipData clipData = data.getClipData();
                if (clipData != null) {
                    List<Uri> uris = new ArrayList<>();
                    for (int i = 0; i < clipData.getItemCount(); i++) {
                        Uri uri = clipData.getItemAt(i).getUri();
                        if (uri != null) {
                            uris.add(uri);
                        }
                    }
                    if (!uris.isEmpty()) {
                        results = uris.toArray(new Uri[0]);
                    }
                } else if (data.getData() != null) {
                    results = new Uri[]{data.getData()};
                }
            }
            if (filePathCallback != null) {
                filePathCallback.onReceiveValue(results);
                filePathCallback = null;
            }
            return;
        }
        super.onActivityResult(requestCode, resultCode, data);
    }

    // ---------------------------------------------------------------------------------------------
    // Overlay host
    // ---------------------------------------------------------------------------------------------

    private final class Sheet {
        final String title;
        final String actionLabel;
        final Runnable action;
        final LinearLayout body;

        Sheet(String title, String actionLabel, Runnable action) {
            this.title = title;
            this.actionLabel = actionLabel;
            this.action = action;
            body = new LinearLayout(MainActivity.this);
            body.setOrientation(LinearLayout.VERTICAL);
            body.setPadding(Ui.dp(MainActivity.this, 20), 0,
                    Ui.dp(MainActivity.this, 20), Ui.dp(MainActivity.this, 14));
        }
    }

    private void dismissOverlay() {
        overlayVisible = false;
        overlayRoot.removeAllViews();
        overlayRoot.setClickable(false);
    }

    private void showSheet(Sheet sheet) {
        dismissOverlay();
        overlayVisible = true;
        overlayRoot.setClickable(true);

        View scrim = new View(this);
        scrim.setBackgroundColor(Ui.SCRIM);
        scrim.setOnClickListener(view -> dismissOverlay());
        overlayRoot.addView(scrim, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        LinearLayout panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setClickable(true);

        GradientDrawable panelBackground = new GradientDrawable();
        panelBackground.setColor(Ui.SURFACE);
        float radius = Ui.dp(this, 24);
        panelBackground.setCornerRadii(new float[]{radius, radius, radius, radius, 0, 0, 0, 0});
        panel.setBackground(panelBackground);
        panel.setElevation(Ui.dp(this, 24));

        FrameLayout handleWrap = new FrameLayout(this);
        handleWrap.setPadding(0, Ui.dp(this, 10), 0, Ui.dp(this, 2));
        View handle = new View(this);
        handle.setBackground(Ui.rounded(0xFFC7D0DC, 2f));
        handleWrap.addView(handle, new FrameLayout.LayoutParams(
                Ui.dp(this, 38), Ui.dp(this, 4), Gravity.CENTER_HORIZONTAL));
        panel.addView(handleWrap, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPadding(Ui.dp(this, 20), Ui.dp(this, 4),
                Ui.dp(this, 12), Ui.dp(this, 6));

        TextView title = Ui.bold(this, sheet.title, 20f, Ui.TEXT);
        title.setLetterSpacing(-0.02f);
        header.addView(title, Ui.lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        if (sheet.actionLabel != null && sheet.action != null) {
            TextView action = Ui.medium(this, sheet.actionLabel, 14f, Ui.BLUE);
            action.setGravity(Gravity.CENTER);
            action.setPadding(Ui.dp(this, 12), Ui.dp(this, 8),
                    Ui.dp(this, 12), Ui.dp(this, 8));
            action.setBackground(Ui.rippleBg(this, 0x00000000, 18f));
            action.setOnClickListener(view -> sheet.action.run());
            header.addView(action);
        }

        ImageButton close = new ImageButton(this);
        close.setImageResource(R.drawable.ic_close);
        close.setColorFilter(Ui.SECONDARY);
        close.setPadding(Ui.dp(this, 8), Ui.dp(this, 8),
                Ui.dp(this, 8), Ui.dp(this, 8));
        close.setScaleType(ImageView.ScaleType.FIT_CENTER);
        close.setBackground(Ui.circleRipple());
        close.setContentDescription("Close");
        close.setOnClickListener(view -> dismissOverlay());
        LinearLayout.LayoutParams closeLp = Ui.lp(Ui.dp(this, 38), Ui.dp(this, 38));
        closeLp.setMarginStart(Ui.dp(this, 2));
        header.addView(close, closeLp);
        panel.addView(header, Ui.lp(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        MaxHeightScrollView scroll = new MaxHeightScrollView(this);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.setOverScrollMode(View.OVER_SCROLL_NEVER);
        scroll.setClipToPadding(false);
        int maxBodyHeight = Math.round(getResources().getDisplayMetrics().heightPixels * 0.62f);
        scroll.setMaxHeight(maxBodyHeight);
        scroll.addView(sheet.body, new ScrollView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        panel.addView(scroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        overlayRoot.addView(panel, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM));

        scrim.setAlpha(0f);
        scrim.animate().alpha(1f).setDuration(180).start();
        panel.setTranslationY(Ui.dp(this, 36));
        panel.setAlpha(0f);
        panel.animate().translationY(0f).alpha(1f)
                .setDuration(220).setInterpolator(new DecelerateInterpolator()).start();
    }

    private void showFullscreenOverlay(View view) {
        dismissOverlay();
        overlayVisible = true;
        overlayRoot.setClickable(true);
        view.setAlpha(0f);
        overlayRoot.addView(view, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        view.animate().alpha(1f).setDuration(150).start();
    }

    // ---------------------------------------------------------------------------------------------
    // Tab switcher
    // ---------------------------------------------------------------------------------------------

    private void showTabSwitcher() {
        TabSwitcherView switcher = new TabSwitcherView(this);
        switcher.render(tabs, tabs.indexOf(currentTab), new TabSwitcherView.Listener() {
            @Override
            public void onTabSelected(int index) {
                dismissOverlay();
                selectTab(index);
            }

            @Override
            public void onTabClosed(int index) {
                closeTab(index);
                showTabSwitcher();
            }

            @Override
            public void onNewTab() {
                dismissOverlay();
                openNewTabAndFocusHome();
            }

            @Override
            public void onDismiss() {
                dismissOverlay();
            }
        });
        showFullscreenOverlay(switcher);
    }

    // ---------------------------------------------------------------------------------------------
    // Main menu
    // ---------------------------------------------------------------------------------------------

    private LinearLayout menuRowShell() {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(Ui.dp(this, 8), 0, Ui.dp(this, 8), 0);
        row.setBackground(Ui.rippleBg(this, 0x00000000, 14f));
        row.setClickable(true);
        row.setFocusable(true);
        return row;
    }

    private LinearLayout menuRow(int iconRes, String label, String trailing, Runnable action) {
        LinearLayout row = menuRowShell();
        row.addView(Ui.icon(this, iconRes, Ui.TEXT, 24),
                Ui.lp(Ui.dp(this, 24), Ui.dp(this, 24)));
        TextView labelView = Ui.regular(this, label, 15.5f, Ui.TEXT);
        LinearLayout.LayoutParams labelLp = Ui.lp(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        labelLp.setMarginStart(Ui.dp(this, 15));
        row.addView(labelView, labelLp);
        if (trailing != null) {
            row.addView(Ui.regular(this, trailing, 12f, Ui.MUTED));
        }
        row.setOnClickListener(view -> action.run());
        return row;
    }

    private LinearLayout.LayoutParams menuRowLp() {
        return Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(this, 54));
    }

    private void showMenuSheet() {
        final BrowserTab tab = currentTab;
        final boolean hasPage = tab != null && !tab.isHome
                && tab.url != null && tab.url.startsWith("http");
        Sheet sheet = new Sheet("Menu", null, null);

        sheet.body.addView(menuRow(R.drawable.ic_add, "New tab", null, () -> {
            dismissOverlay();
            openNewTabAndFocusHome();
        }), menuRowLp());

        sheet.body.addView(menuRow(R.drawable.ic_home, "Home", null, () -> {
            dismissOverlay();
            openNewTabAndFocusHome();
        }), menuRowLp());

        if (hasPage) {
            boolean bookmarked = store.isBookmarked(tab.url);
            sheet.body.addView(menuRow(
                    bookmarked ? R.drawable.ic_bookmark : R.drawable.ic_bookmark_border,
                    bookmarked ? "Remove bookmark" : "Bookmark this page",
                    null,
                    () -> toggleBookmarkForCurrentPage()), menuRowLp());
        }

        sheet.body.addView(menuRow(R.drawable.ic_bookmark, "Bookmarks", null, () -> {
            dismissOverlay();
            showBookmarksSheet();
        }), menuRowLp());

        sheet.body.addView(menuRow(R.drawable.ic_history, "History", null, () -> {
            dismissOverlay();
            showHistorySheet();
        }), menuRowLp());

        sheet.body.addView(menuRow(R.drawable.ic_download, "Downloads", null, () -> {
            dismissOverlay();
            openSystemDownloads();
        }), menuRowLp());

        if (hasPage) {
            sheet.body.addView(menuRow(R.drawable.ic_share, "Share page", null, () -> {
                dismissOverlay();
                shareCurrentPage();
            }), menuRowLp());
        }

        // Desktop site toggle
        LinearLayout desktopRow = menuRowShell();
        desktopRow.addView(Ui.icon(this, R.drawable.ic_desktop, Ui.TEXT, 24),
                Ui.lp(Ui.dp(this, 24), Ui.dp(this, 24)));
        TextView desktopLabel = Ui.regular(this, "Desktop site", 15.5f, Ui.TEXT);
        LinearLayout.LayoutParams desktopLabelLp = Ui.lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        desktopLabelLp.setMarginStart(Ui.dp(this, 15));
        desktopRow.addView(desktopLabel, desktopLabelLp);

        Switch desktopSwitch = new Switch(this);
        int[][] states = new int[][]{
                new int[]{android.R.attr.state_checked},
                new int[]{}
        };
        desktopSwitch.setThumbTintList(new ColorStateList(states,
                new int[]{Ui.BLUE, 0xFFFFFFFF}));
        desktopSwitch.setTrackTintList(new ColorStateList(states,
                new int[]{0xFF8FC3EF, 0xFFC9D2DD}));
        desktopSwitch.setChecked(store.isDesktopMode());
        desktopSwitch.setContentDescription("Desktop site");
        desktopSwitch.setOnCheckedChangeListener((buttonView, isChecked) -> {
            dismissOverlay();
            applyDesktopMode(isChecked);
        });
        desktopRow.addView(desktopSwitch);
        desktopRow.setOnClickListener(view -> desktopSwitch.toggle());
        sheet.body.addView(desktopRow, menuRowLp());

        sheet.body.addView(menuRow(R.drawable.ic_settings, "Settings", null, () -> {
            dismissOverlay();
            showSettingsSheet();
        }), menuRowLp());

        LinearLayout footer = new LinearLayout(this);
        footer.setOrientation(LinearLayout.HORIZONTAL);
        footer.setGravity(Gravity.CENTER_VERTICAL);
        footer.setPadding(Ui.dp(this, 8), Ui.dp(this, 14), Ui.dp(this, 8), Ui.dp(this, 6));
        footer.addView(new VibeLogoView(this), Ui.lp(Ui.dp(this, 22), Ui.dp(this, 22)));
        TextView footerText = Ui.regular(this,
                "Vibe 1.0.0  ·  No accounts. No analytics.", 12f, Ui.MUTED);
        LinearLayout.LayoutParams footerTextLp = Ui.lp(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        footerTextLp.setMarginStart(Ui.dp(this, 9));
        footer.addView(footerText, footerTextLp);
        sheet.body.addView(footer, Ui.lp(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        showSheet(sheet);
    }

    private void toggleBookmarkForCurrentPage() {
        BrowserTab tab = currentTab;
        if (tab == null || tab.isHome || tab.url == null || !tab.url.startsWith("http")) {
            toast("Open a page before bookmarking it.");
            return;
        }
        if (store.isBookmarked(tab.url)) {
            store.removeBookmark(tab.url);
            toast("Bookmark removed");
        } else {
            store.addBookmark(tab.displayTitle(), tab.url);
            toast("Page bookmarked");
        }
        dismissOverlay();
    }

    private void shareCurrentPage() {
        BrowserTab tab = currentTab;
        if (tab == null || tab.isHome || tab.url == null || tab.url.isEmpty()) {
            toast("Open a page to share it.");
            return;
        }
        Intent send = new Intent(Intent.ACTION_SEND);
        send.setType("text/plain");
        send.putExtra(Intent.EXTRA_SUBJECT, tab.displayTitle());
        send.putExtra(Intent.EXTRA_TEXT, tab.url);
        try {
            startActivity(Intent.createChooser(send, "Share page"));
        } catch (ActivityNotFoundException exception) {
            toast("No app can share this page.");
        }
    }

    private void openSystemDownloads() {
        try {
            startActivity(new Intent(DownloadManager.ACTION_VIEW_DOWNLOADS));
        } catch (ActivityNotFoundException exception) {
            toast("No Downloads app was found on this device.");
        }
    }

    private void applyDesktopMode(boolean enabled) {
        store.setDesktopMode(enabled);
        String userAgent = enabled ? desktopUserAgent : mobileUserAgent;
        for (BrowserTab tab : tabs) {
            tab.webView.getSettings().setUserAgentString(userAgent);
        }
        if (currentTab != null && !currentTab.isHome) {
            currentTab.webView.reload();
        }
        toast(enabled ? "Desktop site on" : "Desktop site off");
    }

    // ---------------------------------------------------------------------------------------------
    // History and bookmarks
    // ---------------------------------------------------------------------------------------------

    private String formatTime(long time) {
        if (time <= 0) {
            return "";
        }
        long diff = System.currentTimeMillis() - time;
        if (diff >= 0 && diff < 60_000L) {
            return "Just now";
        }
        if (diff >= 0 && diff < 3_600_000L) {
            return (diff / 60_000L) + " min ago";
        }
        if (diff >= 0 && diff < 86_400_000L) {
            long hours = diff / 3_600_000L;
            return hours + (hours == 1 ? " hr ago" : " hrs ago");
        }
        return DateFormat.getDateInstance(DateFormat.MEDIUM).format(new Date(time));
    }

    private void showHistorySheet() {
        List<BrowserStore.Entry> entries = store.history();
        Sheet sheet = new Sheet("History", entries.isEmpty() ? null : "Clear",
                this::confirmClearHistory);
        if (entries.isEmpty()) {
            addEmptyState(sheet, R.drawable.ic_history, "No history yet",
                    "Pages you visit will appear here. Vibe keeps this list on your device.");
        } else {
            for (BrowserStore.Entry entry : entries) {
                addEntryRow(sheet, entry, true);
            }
        }
        showSheet(sheet);
    }

    private void confirmClearHistory() {
        new AlertDialog.Builder(this)
                .setTitle("Clear history?")
                .setMessage("This removes every page from your Vibe history on this device.")
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Clear", (dialog, which) -> {
                    store.clearHistory();
                    showHistorySheet();
                })
                .show();
    }

    private void showBookmarksSheet() {
        List<BrowserStore.Entry> entries = store.bookmarks();
        Sheet sheet = new Sheet("Bookmarks", null, null);
        if (entries.isEmpty()) {
            addEmptyState(sheet, R.drawable.ic_bookmark_border, "No bookmarks yet",
                    "Open a page, tap the menu, then choose Bookmark this page.");
        } else {
            for (BrowserStore.Entry entry : entries) {
                addEntryRow(sheet, entry, false);
            }
        }
        showSheet(sheet);
    }

    private void addEntryRow(Sheet sheet, BrowserStore.Entry entry, boolean history) {
        String host = Ui.hostOf(entry.url);
        String title = entry.title == null ? "" : entry.title.trim();
        if (title.isEmpty()) {
            title = host.isEmpty() ? entry.url : host;
        }

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(Ui.dp(this, 8), Ui.dp(this, 10),
                Ui.dp(this, 2), Ui.dp(this, 10));
        row.setBackground(Ui.rippleBg(this, 0x00000000, 14f));
        row.setClickable(true);

        String iconKey = host.isEmpty() ? entry.url : host;
        row.addView(Ui.badge(this, Ui.initial(title), 38, Ui.siteColor(iconKey), 15f));

        LinearLayout textColumn = new LinearLayout(this);
        textColumn.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams textLp = Ui.lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        textLp.setMarginStart(Ui.dp(this, 12));
        textLp.setMarginEnd(Ui.dp(this, 6));
        row.addView(textColumn, textLp);

        TextView titleView = Ui.medium(this, title, 14f, Ui.TEXT);
        titleView.setMaxLines(1);
        titleView.setEllipsize(TextUtils.TruncateAt.END);
        textColumn.addView(titleView);

        String meta = history ? host + "  ·  " + formatTime(entry.time) : host;
        TextView metaView = Ui.regular(this, meta, 12f, Ui.MUTED);
        metaView.setMaxLines(1);
        metaView.setEllipsize(TextUtils.TruncateAt.MIDDLE);
        LinearLayout.LayoutParams metaLp = Ui.lp(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        metaLp.topMargin = Ui.dp(this, 2);
        textColumn.addView(metaView, metaLp);

        ImageButton remove = new ImageButton(this);
        remove.setImageResource(R.drawable.ic_close);
        remove.setColorFilter(Ui.MUTED);
        remove.setPadding(Ui.dp(this, 9), Ui.dp(this, 9),
                Ui.dp(this, 9), Ui.dp(this, 9));
        remove.setScaleType(ImageView.ScaleType.FIT_CENTER);
        remove.setBackground(Ui.circleRipple());
        remove.setContentDescription(history ? "Remove from history" : "Remove bookmark");
        remove.setOnClickListener(view -> {
            if (history) {
                store.removeHistory(entry.url);
                showHistorySheet();
            } else {
                store.removeBookmark(entry.url);
                showBookmarksSheet();
            }
        });
        row.addView(remove, Ui.lp(Ui.dp(this, 38), Ui.dp(this, 38)));

        row.setOnClickListener(view -> {
            dismissOverlay();
            loadUrlInCurrentTab(entry.url);
        });
        sheet.body.addView(row, Ui.lp(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
    }

    private void addEmptyState(Sheet sheet, int iconRes, String title, String bodyText) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setGravity(Gravity.CENTER_HORIZONTAL);
        box.setPadding(Ui.dp(this, 12), Ui.dp(this, 34),
                Ui.dp(this, 12), Ui.dp(this, 38));

        ImageView icon = Ui.icon(this, iconRes, Ui.SECONDARY, 36);
        icon.setBackground(Ui.circle(0xFFEEF3F8));
        icon.setPadding(Ui.dp(this, 18), Ui.dp(this, 18),
                Ui.dp(this, 18), Ui.dp(this, 18));
        box.addView(icon, Ui.lp(Ui.dp(this, 72), Ui.dp(this, 72)));

        TextView titleView = Ui.medium(this, title, 17f, Ui.TEXT);
        LinearLayout.LayoutParams titleLp = Ui.lp(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        titleLp.topMargin = Ui.dp(this, 16);
        box.addView(titleView, titleLp);

        TextView body = Ui.regular(this, bodyText, 14f, Ui.SECONDARY);
        body.setGravity(Gravity.CENTER);
        body.setLineSpacing(Ui.dp(this, 2), 1f);
        LinearLayout.LayoutParams bodyLp = Ui.lp(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        bodyLp.topMargin = Ui.dp(this, 6);
        box.addView(body, bodyLp);

        sheet.body.addView(box, Ui.lp(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
    }

    // ---------------------------------------------------------------------------------------------
    // Settings
    // ---------------------------------------------------------------------------------------------

    private LinearLayout choiceRow(String letter, int color, String label, boolean selected,
                                   Runnable action) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(Ui.dp(this, 8), 0, Ui.dp(this, 8), 0);
        row.setBackground(Ui.rippleBg(this, 0x00000000, 14f));
        row.setClickable(true);
        row.setFocusable(true);

        row.addView(Ui.badge(this, letter, 30, color, 13f));
        TextView labelView = Ui.regular(this, label, 15f, Ui.TEXT);
        LinearLayout.LayoutParams labelLp = Ui.lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        labelLp.setMarginStart(Ui.dp(this, 12));
        row.addView(labelView, labelLp);

        if (selected) {
            row.addView(Ui.icon(this, R.drawable.ic_check, Ui.BLUE, 22),
                    Ui.lp(Ui.dp(this, 22), Ui.dp(this, 22)));
        }
        row.setOnClickListener(view -> action.run());
        return row;
    }

    private LinearLayout actionRow(int iconRes, int tint, String title, String subtitle,
                                   Runnable action) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(Ui.dp(this, 8), Ui.dp(this, 10),
                Ui.dp(this, 8), Ui.dp(this, 10));
        row.setBackground(Ui.rippleBg(this, 0x00000000, 14f));
        row.setClickable(true);
        row.setFocusable(true);

        row.addView(Ui.icon(this, iconRes, tint, 24),
                Ui.lp(Ui.dp(this, 24), Ui.dp(this, 24)));

        LinearLayout textColumn = new LinearLayout(this);
        textColumn.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams textLp = Ui.lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        textLp.setMarginStart(Ui.dp(this, 14));
        row.addView(textColumn, textLp);

        textColumn.addView(Ui.medium(this, title, 15f, tint == Ui.DANGER ? Ui.DANGER : Ui.TEXT));
        TextView subtitleView = Ui.regular(this, subtitle, 12f, Ui.MUTED);
        LinearLayout.LayoutParams subtitleLp = Ui.lp(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        subtitleLp.topMargin = Ui.dp(this, 2);
        textColumn.addView(subtitleView, subtitleLp);

        row.addView(Ui.icon(this, R.drawable.ic_chevron_right, Ui.MUTED, 20),
                Ui.lp(Ui.dp(this, 20), Ui.dp(this, 20)));
        row.setOnClickListener(view -> action.run());
        return row;
    }

    private void showSettingsSheet() {
        Sheet sheet = new Sheet("Settings", null, null);

        TextView engineLabel = Ui.sectionLabel(this, "Search engine");
        LinearLayout.LayoutParams sectionLp = Ui.lp(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        sectionLp.topMargin = Ui.dp(this, 4);
        sectionLp.bottomMargin = Ui.dp(this, 6);
        sectionLp.leftMargin = Ui.dp(this, 8);
        sheet.body.addView(engineLabel, sectionLp);

        String current = store.getSearchEngine();
        String[][] engines = {
                {BrowserStore.ENGINE_BING, "Bing", "B", "#0F6CBD"},
                {BrowserStore.ENGINE_GOOGLE, "Google", "G", "#1A73E8"},
                {BrowserStore.ENGINE_DUCKDUCKGO, "DuckDuckGo", "D", "#DE5833"},
                {BrowserStore.ENGINE_BRAVE, "Brave", "B", "#FB542B"}
        };
        for (String[] engine : engines) {
            final String id = engine[0];
            final String name = engine[1];
            int color = Color.parseColor(engine[3]);
            LinearLayout row = choiceRow(engine[2], color, name, id.equals(current), () -> {
                store.setSearchEngine(id);
                homeView.setSearchEngineName(name);
                showSettingsSheet();
                toast("Search engine set to " + name);
            });
            sheet.body.addView(row, Ui.lp(
                    ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(this, 48)));
        }

        View divider = Ui.divider(this);
        LinearLayout.LayoutParams dividerLp = Ui.lp(
                ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, Ui.dp(this, 0.7f)));
        dividerLp.topMargin = Ui.dp(this, 10);
        dividerLp.bottomMargin = Ui.dp(this, 12);
        sheet.body.addView(divider, dividerLp);

        TextView privacyLabel = Ui.sectionLabel(this, "Privacy & data");
        LinearLayout.LayoutParams privacyLp = Ui.lp(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        privacyLp.leftMargin = Ui.dp(this, 8);
        privacyLp.bottomMargin = Ui.dp(this, 4);
        sheet.body.addView(privacyLabel, privacyLp);

        sheet.body.addView(actionRow(R.drawable.ic_trash, Ui.DANGER,
                "Clear browsing data", "History, cookies, cache and site data",
                this::confirmClearBrowsingData), Ui.lp(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        TextView aboutLabel = Ui.sectionLabel(this, "About");
        LinearLayout.LayoutParams aboutLp = Ui.lp(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        aboutLp.topMargin = Ui.dp(this, 8);
        aboutLp.bottomMargin = Ui.dp(this, 8);
        aboutLp.leftMargin = Ui.dp(this, 8);
        sheet.body.addView(aboutLabel, aboutLp);

        LinearLayout aboutCard = new LinearLayout(this);
        aboutCard.setOrientation(LinearLayout.HORIZONTAL);
        aboutCard.setGravity(Gravity.CENTER_VERTICAL);
        aboutCard.setPadding(Ui.dp(this, 14), Ui.dp(this, 14),
                Ui.dp(this, 14), Ui.dp(this, 14));
        aboutCard.setBackground(Ui.rounded(0xFFF4F7FB, 16f));

        aboutCard.addView(new VibeLogoView(this), Ui.lp(Ui.dp(this, 34), Ui.dp(this, 34)));

        LinearLayout aboutText = new LinearLayout(this);
        aboutText.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams aboutTextLp = Ui.lp(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        aboutTextLp.setMarginStart(Ui.dp(this, 12));
        aboutCard.addView(aboutText, aboutTextLp);

        aboutText.addView(Ui.medium(this, "Vibe 1.0.0", 14f, Ui.TEXT));
        TextView aboutBody = Ui.regular(this,
                "No accounts and no analytics. History, bookmarks and settings stay on this device.",
                12.5f, Ui.SECONDARY);
        aboutBody.setLineSpacing(Ui.dp(this, 1.5f), 1f);
        LinearLayout.LayoutParams aboutBodyLp = Ui.lp(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        aboutBodyLp.topMargin = Ui.dp(this, 3);
        aboutText.addView(aboutBody, aboutBodyLp);

        sheet.body.addView(aboutCard, Ui.lp(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        showSheet(sheet);
    }

    private void confirmClearBrowsingData() {
        new AlertDialog.Builder(this)
                .setTitle("Clear browsing data?")
                .setMessage("This removes history, cookies, cache and site data stored on this "
                        + "device. Bookmarks and settings are kept.")
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Clear", (dialog, which) -> clearBrowsingData())
                .show();
    }

    private void clearBrowsingData() {
        store.clearHistory();
        try {
            WebViewDatabase database = WebViewDatabase.getInstance(this);
            database.clearFormData();
            database.clearHttpAuthUsernamePassword();
        } catch (Exception ignored) {
            // Some OEM WebView builds do not implement every database helper; cache/cookies still clear.
        }
        CookieManager cookieManager = CookieManager.getInstance();
        cookieManager.removeAllCookies(null);
        cookieManager.flush();
        WebStorage.getInstance().deleteAllData();
        for (BrowserTab tab : tabs) {
            tab.webView.clearCache(true);
            tab.webView.clearHistory();
        }
        if (currentTab != null && !currentTab.isHome
                && currentTab.url != null && currentTab.url.startsWith("http")) {
            currentTab.webView.reload();
        }
        dismissOverlay();
        toast("Browsing data cleared");
    }

    private void toast(String message) {
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show();
    }
}
