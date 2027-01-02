package app.tubestream.extension.stremio;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.DownloadManager;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.database.Cursor;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.LayerDrawable;
import android.graphics.drawable.RippleDrawable;
import android.view.animation.PathInterpolator;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.Uri;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.util.Base64;
import android.text.Editable;
import android.text.InputType;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.CheckBox;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;

import app.tubestream.extension.cloudstream.CloudStreamExtension;
import app.tubestream.extension.nuvio.NuvioPluginBridge;
import app.tubestream.extension.nuvio.NuvioPluginStore;
import app.tubestream.extension.nuvio.NuvioRepo;
import app.tubestream.extension.nuvio.NuvioScraper;
import app.tubestream.extension.nuvio.NuvioStreamCache;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletionService;
import java.util.concurrent.ExecutorCompletionService;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

/**
 * Compact, minimal TubeStream (Stremio/Nuvio-style) Activity matching the web preview.
 * Dynamically inherits YouTube's active theme (Morphe custom hex, AMOLED, Material You)
 * via HostUiBridge. Zero external JSON or image library dependencies.
 */
public final class StremioActivity extends Activity {
    private static final int REQ_EXPORT_BACKUP = 4101;
    private static final int REQ_IMPORT_BACKUP = 4102;
    private static final int REQ_IMPORT_COLLECTIONS = 4103;
    private static final int REQ_DRIVE_AUTH = 4104;
    private String pendingDriveAction = "connect"; // "connect" | "backup" | "restore"
    private boolean driveBackupInProgress = false;
    private volatile boolean pairingDialogCancelled = false;
    private String homeHeroRowKey = "";
    private boolean draggingRow;
    private static final int MAX_BACKUP_BYTES = 4 * 1024 * 1024;
    private static final int HOME_INITIAL_CATALOGS = 6;
    private static final int HOME_BATCH_CATALOGS = 5;
    private static final String[] DISCOVER_GENRES = {
        "All", "Action", "Adventure", "Animation", "Comedy", "Crime",
        "Documentary", "Drama", "Fantasy", "Horror", "Mystery", "Sci-Fi", "Thriller"
    };

    private final ExecutorService executor = Executors.newFixedThreadPool(3);
    private final ExecutorService catalogExecutor = Executors.newFixedThreadPool(3);
    private final ExecutorService tapExecutor = Executors.newFixedThreadPool(3);
    private final ExecutorService tapFanoutPool = Executors.newCachedThreadPool();
    private final ExecutorService streamExecutor = Executors.newFixedThreadPool(4);
    private final ExecutorService streamFanoutPool = Executors.newCachedThreadPool();
    private final ExecutorService searchExecutor = Executors.newSingleThreadExecutor();
    private final ExecutorService searchFanoutPool = Executors.newFixedThreadPool(6);
    private final ExecutorService manifestPool = Executors.newFixedThreadPool(4);
    private final Handler main = new Handler(Looper.getMainLooper());
    private StremioClient client;

    private AddonStore addonStore;
    private LibraryStore libraryStore;

    private int bgColor;
    private int surfaceColor;
    private int surface2Color;
    private int textPrimary;
    private int textSecondary;
    private int dividerColor;
    private int accentColor;
    private int onAccentColor = Color.WHITE;
    private LinearLayout sourceButton;
    private TextView sourceLabel;
    /** Settings → Home: which tab of the row editor, the multi-select, and the open groups. */
    private String rowTab = "all";
    private Set<String> selectedRows; // null = not selecting
    private final Set<String> openSources = new HashSet<>();
    private LinearLayout rowEditorSlot;
    private LinearLayout selectBar;
    private String focusRowKey; // row to scroll to when Settings → Home opens from a long-press
    private int accentContainerColor;
    private int onAccentContainerColor;
    private boolean darkMode;
    private boolean materialMode;
    private float density = 1f;
    private volatile String cachedStorageSummary = "";
    private volatile String cachedPosterStats = "";
    private volatile String cachedCatalogStats = "";
    private volatile long cachedPosterFiles = 0L;
    private volatile long cachedPosterBytes = 0L;
    private volatile long cachedCatalogFiles = 0L;
    private volatile long cachedCatalogBytes = 0L;
    private volatile boolean cachedStatsLoaded = false;
    private volatile app.tubestream.extension.update.AppUpdateChecker.UpdateInfo pendingUpdateInfo = null;
    private volatile String updateStatusNote = "";
    private volatile boolean updateChecking = false;
    private volatile boolean lastUpdateCheckFailed = false;
    private static volatile boolean embeddedFontChecked = false;
    private static volatile Typeface embeddedBaseTypeface = null;
    private static volatile String embeddedFontFileName = "";

    private final List<LoadedAddon> addons = new java.util.concurrent.CopyOnWriteArrayList<>();
    private final List<LibraryStore.AddonCollectionGroup> addonCollectionGroups = new java.util.concurrent.CopyOnWriteArrayList<>();
    private final List<HomeRow> homePendingRows = new ArrayList<>();
    private LinearLayout homeCatalogsSlot;
    private TextView homeLoadMoreBtn;
    private boolean homeAppendingBatch = false;
    private ScrollView mainScroll;
    private final Map<String, Integer> scrollMemory = new HashMap<>();
    private final Map<String, Integer> shelfScrollMemory = new HashMap<>();
    private String renderedKey;
    private boolean userTouchedScroll;
    private final List<JSONObject> heroItems = new ArrayList<>();
    private int heroIndex = 0;

    private String activeTab = "home";
    /** null = the settings category list. */
    private String settingsPage = null;
    private String homeLayoutTab = "hero";
    private String appearanceTab = "theme";
    private boolean showAppearancePreview = true;
    private String previewDockTab = "home";
    private boolean previewDockScrollHidden = false;
    private boolean showLiveHeroPreview = true;
    private boolean showLiveCardPreview = true;
    private String rowSearchQuery = "";
    private String settingsSearchQuery = "";
    private String discoverType = "all";
    private String discoverGenre = "All";
    private String discoverSort = "featured";
    private int discoverCatalogIdx = 0;
    private String libraryFilter = "suggest";
    private boolean suggesting;
    private final Set<String> suggestTried = new HashSet<>(); // one automatic build per run
    private String libraryTab = "watching";
    private boolean librarySyncing;
    private boolean finishedSynced; // one automatic sync per run when Finished is first opened
    private String lastSearchQuery = "";
    private LibraryStore.AddonCollectionFolder activeAddonCollection = null;
    private RowPage activeRowPage;
    private LinearLayout rowPageGrid;
    private TextView rowPageStatus;
    private int rowPageShown;
    private DetailsPageState activeDetails = null;
    private int detailsGeneration = 0;
    private volatile int instantPlayGeneration = 0;
    private final List<Future<?>> activeDetailsFutures = new ArrayList<>();
    private final List<Future<?>> activeInstantPlayFutures = new ArrayList<>();
    private FrameLayout instantPlayOverlay;
    private TextView instantPlayStatusTv;
    private final List<Future<?>> activeSearchFutures = new ArrayList<>();
    private boolean homeStaleBannerShown = false;
    private final Map<String, String> addonTestStatus = new HashMap<>();
    private boolean addonInstalling = false;
    private String addonInstallError = "";
    private String addonDraftUrl = "";
    private String addonFilter = "all";
    private String cloudStreamDraftRepoUrl = "";
    private String cloudStreamStatusMessage = "";
    private boolean cloudStreamBusy = false;
    private StreamFilter streamFilter;
    /** Null shows the repository list, "" the downloaded extensions, otherwise that repository. */
    private String cloudStreamRepo;
    private String cloudStreamType = "";
    private String cloudStreamLanguage = "";
    private String cloudStreamQuery = "";
    // Installed extensions that offer their own settings screen
    private java.util.Set<String> cloudStreamWithSettings = new java.util.HashSet<>();
    private boolean cloudStreamSettingsLookup = false;
    private String cloudStreamSettingsOpened = null;
    private String nuvioPluginDraftUrl = "";
    private String nuvioPluginStatusMessage = "";
    private boolean nuvioPluginBusy = false;
    private String nuvioPluginRepo = null;
    private String nuvioPluginQuery = "";
    private String nuvioPluginLastBannerMsg = "";
    private boolean nuvioPluginBannerDismissed = false;
    private LinearLayout libraryDownloadsWrap = null;
    private final Runnable downloadsPollRunnable = new Runnable() {
        @Override
        public void run() {
            if (!"library".equals(activeTab) || activeDetails != null || isFinishing() || isDestroyed()) {
                return;
            }
            if (refreshLibraryDownloads()) {
                main.postDelayed(this, 1500L);
            }
        }
    };
    private Runnable pendingSearchRunnable = null;
    private int reloadGeneration = 0;
    private int searchGeneration = 0;
    private int discoverGeneration = 0;
    private String[] episodeIds;
    private String[] episodeLabels;
    private boolean[] episodeUnaired;

    private LinearLayout topBar;
    private View topDivider;
    private View topBack;
    private String shownKey;
    private String lastNavTab;
    private boolean glassChecked = false;
    private int glassSignature = 0;
    private LinearLayout bodyContainer;
    private TextView headerTitle;
    private TextView headerSubtitle;
    private Button topBarAction;
    private LinearLayout bottomNav;
    private View navDockScrim;
    private LinearLayout navDockContainer;
    private LinearLayout navSearchPill;
    private EditText navSearchInput;
    private ImageView navSearchIcon;
    private TextView navSearchClose;
    private LinearLayout navTabPill;
    private FrameLayout navSearchFab;
    private ImageView navSearchFabIcon;
    private boolean navSearchOpen = false;
    private boolean sourceButtonWasShown = false;
    private boolean navHiddenByScroll = false;
    private int lastNavScrollY = 0;
    private boolean navSearchSuppressWatcher = false;
    private Runnable navSearchDebounceRunnable = null;
    private FrameLayout ptrIndicator;
    private ImageView ptrArrow;
    private ProgressBar ptrSpinner;
    private boolean ptrRefreshing = false;
    private final Runnable ptrTimeoutRunnable = this::finishPullToRefresh;
    private FrameLayout heroSlot;
    // Home draws its hero behind the status bar; these float above the scroll view
    private boolean homeFullBleed;
    private View statusFade;
    private FrameLayout homeBack;
    private int heroCardHeight;
    private ImageView heroBackdropView;
    private LinearLayout homeBannerSlot;

    private static final long HERO_INTERVAL_MS = 5000L;
    // +1 / -1 while the next portrait hero card should crossfade
    private int heroSlideDir;
    private boolean heroTouched;
    private HeroCarouselState heroCarouselState;
    private android.animation.ValueAnimator heroCardAnimator;

    // Keeps ticking from onResume to onPause, so a re-render can never leave the hero frozen
    private final Runnable heroAutoAdvance = new Runnable() {
        @Override
        public void run() {
            if (!heroTouched && "home".equals(activeTab) && activeDetails == null && activeAddonCollection == null
                    && heroSlot != null && heroSlot.isAttachedToWindow()
                    && heroItems.size() > 1 && libraryStore.getAutoRotateHero()
                    && (mainScroll == null || mainScroll.getScrollY() < heroCardHeight)) {
                showHero(heroIndex + 1, 1);
            }
            restartHeroTimer();
        }
    };

    private void restartHeroTimer() {
        main.removeCallbacks(heroAutoAdvance);
        main.postDelayed(heroAutoAdvance, HERO_INTERVAL_MS);
    }

    private void cancelHeroCardAnimator() {
        if (heroCardAnimator != null) {
            heroCardAnimator.cancel();
            heroCardAnimator = null;
        }
    }

    private int circularHeroOffset(int idx, int centerIdx, int count) {
        if (count <= 0) return 0;
        int diff = (idx - centerIdx + count) % count;
        if (diff > count / 2) diff -= count;
        return diff;
    }

    private void showHero(int index, int direction) {
        if (heroItems.isEmpty()) return;
        int count = heroItems.size();
        int nextIdx = Math.floorMod(index, count);
        String style = libraryStore.getHeroStyle();
        if (heroCarouselState != null
                && heroCarouselState.matches(style, heroItems, currentHeroVisibilityKey(), heroSlot)) {
            transitionHeroCarouselInPlace(nextIdx, direction);
            return;
        }
        heroIndex = nextIdx;
        heroSlideDir = direction;
        renderHeroCard();
    }

    private static final class LoadedAddon {
        final String manifestUrl;
        final String name;
        final JSONObject manifest;

        LoadedAddon(String manifestUrl, JSONObject manifest) {
            this.manifestUrl = manifestUrl;
            this.manifest = manifest;
            this.name = manifest.optString("name", "Addon");
        }
    }

    private static final String CONTINUE_ROW = "cw";
    // Home's Continue watching section, redrawn on its own after playback
    private LinearLayout continueSlot;

    /** A row opened on its own page. Holds what has loaded so returning from details keeps it. */
    private static final class RowPage {
        final CatalogRef ref;
        final List<JSONObject> items = new ArrayList<>();
        final Set<String> seen = new HashSet<>();
        int received;
        boolean loading;
        boolean done;

        RowPage(CatalogRef ref) {
            this.ref = ref;
        }
    }

    private static final class HomeRow {
        final String key;
        final String addonTag;
        final String title;
        final String subtitle;
        final CatalogRef ref;                              // null for a collection group
        final LibraryStore.AddonCollectionGroup group;     // null for a catalog

        HomeRow(String key, String addonTag, String title, String subtitle,
                CatalogRef ref, LibraryStore.AddonCollectionGroup group) {
            this.key = key;
            this.addonTag = addonTag;
            this.title = title;
            this.subtitle = subtitle;
            this.ref = ref;
            this.group = group;
        }
    }

    private static final class CatalogRef {
        final LoadedAddon addon;
        final String type;
        final String id;
        final String label;
        final boolean showInHome;

        CatalogRef(LoadedAddon addon, String type, String id, String label, boolean showInHome) {
            this.addon = addon;
            this.type = type;
            this.id = id;
            this.label = label;
            this.showInHome = showInHome;
        }
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        try {
            app.tubestream.extension.cloudstream.CloudStreamBridge.initialize(getApplicationContext());
            app.tubestream.extension.cloudstream.CloudStreamBridge.setActivity(this);
            addonStore = AddonStore.getInstance(this);
            new CloudstreamBridge(this).syncVirtualAddonRegistration(addonStore);
            syncExtensionAddons();
            libraryStore = LibraryStore.getInstance(this);
            app.tubestream.extension.account.BackupManager.initialize(getApplicationContext());
            app.tubestream.extension.tracking.TrackerSyncManager.initialize(getApplicationContext());
            app.tubestream.extension.tracking.TrackerSyncManager.rescheduleAutoSync(getApplicationContext());
            streamFilter = new StreamFilter(this);
            client = new StremioClient(this);
            density = getResources().getDisplayMetrics().density;
            String themeMode = libraryStore.getThemeMode();
            materialMode = "material".equals(themeMode);
            if ("light".equals(themeMode)) {
                darkMode = false;
            } else if ("dark".equals(themeMode) || "amoled".equals(themeMode)) {
                darkMode = true;
            } else if (CustomColors.MODE.equals(themeMode)) {
                darkMode = CustomColors.isDark(CustomColors.parse(
                    libraryStore.getCustomBackground(), CustomColors.DEFAULT_BACKGROUND));
            } else if (getIntent() != null && getIntent().hasExtra("host_dark_mode")) {
                darkMode = getIntent().getBooleanExtra("host_dark_mode", true);
            } else {
                darkMode = StremioExtension.isDarkMode(this);
            }

            setTheme(darkMode ? android.R.style.Theme_DeviceDefault_NoActionBar
                : android.R.style.Theme_DeviceDefault_Light_NoActionBar);

            if (materialMode) {
                if (darkMode) {
                    bgColor = Color.parseColor("#0D1016");
                    surfaceColor = Color.parseColor("#171B24");
                    surface2Color = Color.parseColor("#222836");
                    dividerColor = Color.argb(23, 226, 232, 240);
                    textPrimary = Color.parseColor("#EEF2F8");
                    textSecondary = Color.parseColor("#98A3B5");
                    accentColor = Color.parseColor("#0A84FF");
                    accentContainerColor = Color.argb(56, 10, 132, 255);
                    onAccentContainerColor = Color.parseColor("#A6D4FF");
                } else {
                    bgColor = Color.parseColor("#F5F7FB");
                    surfaceColor = Color.parseColor("#ECEFF6");
                    surface2Color = Color.parseColor("#E2E7F0");
                    dividerColor = Color.argb(20, 15, 23, 42);
                    textPrimary = Color.parseColor("#111318");
                    textSecondary = Color.parseColor("#5A6270");
                    accentColor = Color.parseColor("#007AFF");
                    accentContainerColor = Color.argb(36, 0, 122, 255);
                    onAccentContainerColor = Color.parseColor("#0055B3");
                }
            } else if (CustomColors.MODE.equals(themeMode)) {
                applyCustomColors();
            } else if ("amoled".equals(themeMode)) {
                bgColor = Color.parseColor("#000000");
                surfaceColor = Color.parseColor("#111113");
                surface2Color = Color.parseColor("#1D1D21");
                dividerColor = Color.argb(23, 255, 255, 255);
                textPrimary = Color.parseColor("#F5F5F7");
                textSecondary = Color.parseColor("#9797A0");
                accentColor = Color.parseColor("#E50914");
                accentContainerColor = Color.argb(42, 229, 9, 20);
                onAccentContainerColor = Color.parseColor("#FF6B73");
            } else {
                bgColor = HostUiBridge.resolveBgColor(this, darkMode);
                surfaceColor = HostUiBridge.resolveSurfaceColor(this, darkMode);
                surface2Color = darkMode ? Color.parseColor("#232327") : Color.parseColor("#E9E9EE");
                textPrimary = HostUiBridge.resolveTextPrimary(this, darkMode);
                textSecondary = HostUiBridge.resolveTextSecondary(this, darkMode);
                dividerColor = HostUiBridge.resolveDividerColor(this, darkMode);
                accentColor = HostUiBridge.resolveAccentRed(this);
                accentContainerColor = darkMode ? Color.argb(38, 255, 0, 51) : Color.argb(24, 255, 0, 51);
                onAccentContainerColor = accentColor;
                Integer hostBg = StremioExtension.hostBackgroundColor(this);
                if (hostBg != null && HostUiBridge.isColorDark(hostBg) == darkMode) {
                    int lift = darkMode ? Color.WHITE : Color.BLACK;
                    bgColor = hostBg;
                    surfaceColor = HostUiBridge.blendTowards(hostBg, lift, 0.07f);
                    surface2Color = HostUiBridge.blendTowards(hostBg, lift, 0.12f);
                }
            }
            if (materialMode && android.os.Build.VERSION.SDK_INT >= 31) applyMaterialYouColors();
            onAccentColor = CustomColors.MODE.equals(themeMode) ? CustomColors.textOn(accentColor) : Color.WHITE;
            if (getWindow() != null) {
                getWindow().setBackgroundDrawable(new ColorDrawable(bgColor));
            }
            HostUiBridge.syncSystemBars(this, bgColor, darkMode);

            LinearLayout root = new LinearLayout(this);
            root.setOrientation(LinearLayout.VERTICAL);
            root.setBackgroundColor(bgColor);

            // Minimal top bar matching the Nuvio web preview
            topBar = new LinearLayout(this);
            topBar.setOrientation(LinearLayout.HORIZONTAL);
            topBar.setGravity(Gravity.CENTER_VERTICAL);
            topBar.setBackgroundColor(bgColor);
            topBar.setPadding(dp(8), dp(8), dp(14), dp(8));

            View backBtn = HostUiBridge.createOverlayButton(
                this, HostUiBridge.ICON_BACK, "←", "Back", false, textPrimary, v -> onBackPressed()
            );
            topBar.addView(backBtn);
            topBack = backBtn;
            topBar.setMinimumHeight(dp(56));

            LinearLayout titleWrap = new LinearLayout(this);
            titleWrap.setOrientation(LinearLayout.VERTICAL);
            titleWrap.setPadding(dp(6), 0, dp(8), 0);

            headerTitle = label("TubeStream", 16, true, textPrimary);
            headerTitle.setTag("title_font");
            headerTitle.setTypeface(resolveTypeface(true, true));
            headerTitle.setLetterSpacing(-0.02f);
            headerTitle.setIncludeFontPadding(false);
            headerTitle.setSingleLine(true);
            headerTitle.setEllipsize(TextUtils.TruncateAt.END);
            titleWrap.addView(headerTitle);

            headerSubtitle = label("", 11, false, textSecondary);
            headerSubtitle.setSingleLine(true);
            headerSubtitle.setEllipsize(TextUtils.TruncateAt.END);
            headerSubtitle.setIncludeFontPadding(false);
            headerSubtitle.setPadding(0, dp(1), 0, 0);
            headerSubtitle.setVisibility(View.GONE);
            titleWrap.addView(headerSubtitle);

            topBar.addView(titleWrap, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            topBarAction = tintedPillButton("", accentColor);
            topBarAction.setVisibility(View.GONE);
            topBar.addView(topBarAction, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(32)));

            root.addView(topBar);
            topDivider = divider();
            root.addView(topDivider);

            FrameLayout pullWrapper = new FrameLayout(this);

            PullRefreshScrollView scroll = new PullRefreshScrollView(this);
            mainScroll = scroll;
            scroll.setOverScrollMode(View.OVER_SCROLL_NEVER);
            scroll.setOnScrollChangeListener((v, sx, sy, ox, oy) -> {
                PosterLoader.scheduleVisibilityCheck();
                maybeAppendMoreHomeCatalogs();
                maybeLoadMoreRowPage();
                updateHomeChrome();
                updateNavDockOnScroll(sy);
            });
            scroll.setFillViewport(true);
            bodyContainer = new LinearLayout(this);
            bodyContainer.setOrientation(LinearLayout.VERTICAL);
            int sidePad = dp(isExpandedTablet() ? 28 : (isTabletWidth() ? 20 : 12));
            bodyContainer.setPadding(sidePad, dp(10), sidePad, navBodyBottomPadPx(false));
            bodyContainer.setClipToPadding(false);
            scroll.addView(bodyContainer);
            pullWrapper.addView(scroll, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
            ));

            // Sleek floating circular pull-to-refresh indicator (zero AndroidX SwipeRefreshLayout dep)
            ptrIndicator = new FrameLayout(this);
            ptrIndicator.setBackground(roundedBg(surfaceColor, 19, dividerColor, 1));
            ptrIndicator.setElevation(dp(6));
            ptrIndicator.setTranslationY(-dp(48));
            ptrIndicator.setAlpha(0f);
            ptrIndicator.setVisibility(View.GONE);

            ptrArrow = new ImageView(this);
            ptrArrow.setImageDrawable(makeNavRefreshDrawable(textSecondary));
            ptrArrow.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
            ptrIndicator.addView(ptrArrow, new FrameLayout.LayoutParams(dp(18), dp(18), Gravity.CENTER));

            ptrSpinner = new ProgressBar(this);
            ptrSpinner.setIndeterminateTintList(ColorStateList.valueOf(accentColor));
            ptrSpinner.setVisibility(View.GONE);
            ptrIndicator.addView(ptrSpinner, new FrameLayout.LayoutParams(dp(20), dp(20), Gravity.CENTER));

            pullWrapper.addView(ptrIndicator, new FrameLayout.LayoutParams(
                dp(38), dp(38), Gravity.TOP | Gravity.CENTER_HORIZONTAL
            ));

            statusFade = new View(this);
            statusFade.setBackgroundColor(bgColor);
            statusFade.setVisibility(View.GONE);
            pullWrapper.addView(statusFade, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, Gravity.TOP
            ));
            // Floating source chooser, above the Settings tab
            sourceButton = new LinearLayout(this);
            sourceButton.setGravity(Gravity.CENTER_VERTICAL);
            sourceButton.setPadding(dp(14), 0, dp(16), 0);
            sourceButton.setBackground(roundedBg(surface2Color, 16, dividerColor, 1));
            sourceButton.setElevation(dp(6));
            sourceButton.setVisibility(View.GONE);
            ImageView sourceIcon = new ImageView(this);
            sourceIcon.setImageDrawable(UiIcons.get("filter", textPrimary));
            sourceButton.addView(sourceIcon, new LinearLayout.LayoutParams(dp(18), dp(18)));
            sourceLabel = label("", 13, true, textPrimary);
            sourceLabel.setSingleLine(true);
            sourceLabel.setEllipsize(TextUtils.TruncateAt.END);
            sourceLabel.setMaxWidth(dp(150));
            sourceLabel.setPadding(dp(10), 0, 0, 0);
            sourceButton.addView(sourceLabel);
            FrameLayout.LayoutParams sourceLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(46), Gravity.BOTTOM | Gravity.END);
            sourceLp.setMargins(0, 0, dp(12), dp(12));
            pullWrapper.addView(sourceButton, sourceLp);

            // Actions for the rows picked in Settings → Home
            selectBar = new LinearLayout(this);
            selectBar.setOrientation(LinearLayout.VERTICAL);
            selectBar.setPadding(dp(12), dp(6), dp(12), dp(10));
            selectBar.setBackground(roundedBg(surface2Color, 16, dividerColor, 1));
            selectBar.setElevation(dp(8));
            selectBar.setClickable(true);
            selectBar.setVisibility(View.GONE);
            FrameLayout.LayoutParams selectLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM);
            selectLp.setMargins(dp(8), 0, dp(8), dp(8));
            pullWrapper.addView(selectBar, selectLp);

            homeBack = new FrameLayout(this);
            GradientDrawable backCircle = new GradientDrawable();
            backCircle.setShape(GradientDrawable.OVAL);
            backCircle.setColor(Color.argb(110, 0, 0, 0));
            homeBack.setBackground(backCircle);
            homeBack.addView(HostUiBridge.createOverlayButton(
                this, HostUiBridge.ICON_BACK, "←", "Back", false, Color.WHITE, v -> onBackPressed()
            ), new FrameLayout.LayoutParams(dp(40), dp(40), Gravity.CENTER));
            homeBack.setVisibility(View.GONE);
            pullWrapper.addView(homeBack, new FrameLayout.LayoutParams(dp(40), dp(40), Gravity.TOP | Gravity.START));
            pullWrapper.setClipChildren(false);
            pullWrapper.setClipToPadding(false);
            buildFloatingNavDock(pullWrapper);
            root.addView(pullWrapper, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

            setContentView(root);
            // The launch theme's dark window gives way to the chosen theme
            getWindow().setBackgroundDrawable(new ColorDrawable(bgColor));
            if (shouldPlayOpening(savedInstanceState)) showOpeningScreen();
            renderBottomNav();
            matchSplashToTheme();
            if (restoreSavedAddons()) {
                // Everything on screen at once; the network refresh only redraws if something changed
                renderActiveTab();
                refreshAddonCollectionsAsync(reloadGeneration);
                reloadAddonsAndRender(true);
            } else {
                reloadAddonsAndRender();
            }
            // Posters wait for their views to be attached and laid out
            root.post(PosterLoader::scheduleVisibilityCheck);
            if (getIntent() != null && getIntent().getBooleanExtra(EXTRA_REOPEN_APPEARANCE, false)) {
                getIntent().removeExtra(EXTRA_REOPEN_APPEARANCE);
                switchTab("settings");
                openSettingsPage("appearance");
            }
            handleOAuthRedirectIntent(getIntent());
            // An update prompt waits until the opening screen has gone
            if (!openingOnScreen) maybeRunSilentUpdateCheck();
        } catch (Throwable t) {
            showStartupError(t);
        }
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handleOAuthRedirectIntent(intent);
    }

    @Override
    public void onConfigurationChanged(android.content.res.Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        if (bodyContainer != null) {
            int sidePad = dp(isExpandedTablet() ? 28 : (isTabletWidth() ? 20 : 12));
            if (activeDetails != null) bodyContainer.setPadding(0, 0, 0, 0);
            else bodyContainer.setPadding(sidePad, dp(10), sidePad, navBodyBottomPadPx(false));
        }
        if (!isFinishing() && !isDestroyed()) {
            View focused = getCurrentFocus();
            if (!(focused instanceof EditText)) {
                renderActiveTab();
            }
        }
    }

    private void showStartupError(Throwable t) {
        try {
            android.util.Log.e("TubeStream", "StremioActivity failed to start", t);
            ScrollView sv = new ScrollView(this);
            sv.setBackgroundColor(Color.parseColor("#0F0F0F"));
            LinearLayout box = new LinearLayout(this);
            box.setOrientation(LinearLayout.VERTICAL);
            box.setPadding(dp(18), dp(28), dp(18), dp(24));
            TextView title = new TextView(this);
            title.setText("TubeStream failed to open");
            title.setTextColor(Color.WHITE);
            title.setTextSize(18f);
            title.setTypeface(Typeface.DEFAULT_BOLD);
            box.addView(title);
            TextView detail = new TextView(this);
            String msg = t.getClass().getName() + (t.getMessage() != null ? (": " + t.getMessage()) : "");
            detail.setText(msg);
            detail.setTextColor(Color.parseColor("#FF8A80"));
            detail.setTextSize(13f);
            detail.setPadding(0, dp(10), 0, dp(16));
            box.addView(detail);
            Button closeBtn = new Button(this);
            closeBtn.setText("Close");
            closeBtn.setOnClickListener(v -> finish());
            box.addView(closeBtn);
            sv.addView(box);
            setContentView(sv);
        } catch (Throwable ignored) {
            finish();
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        applyCloudStreamExtensionSettings();
        if (bodyContainer == null || headerTitle == null || addonStore == null) return;
        try {
            String tm = libraryStore.getThemeMode();
            if ("auto".equals(tm) || "material".equals(tm)) {
                boolean latestDark = StremioExtension.isDarkMode(this);
                if (getIntent() != null && getIntent().hasExtra("host_dark_mode")) {
                    latestDark = getIntent().getBooleanExtra("host_dark_mode", latestDark);
                }
                if (latestDark != darkMode) {
                    recreate();
                    return;
                }
            }
            if (activeDetails != null) {
                refreshDetailsActionRow(activeDetails);
            } else if ("library".equals(activeTab) || ("home".equals(activeTab) && libraryStore.getHideWatched())) {
                renderActiveTab();
            } else if ("home".equals(activeTab) && continueSlot != null && continueSlot.isAttachedToWindow()) {
                continueSlot.removeAllViews();
                renderContinueWatching(continueSlot, libraryStore.getContinueWatching());
            }
            heroTouched = false;
            restartHeroTimer();
            PosterLoader.scheduleVisibilityCheck();
            app.tubestream.extension.tracking.TrackerSyncManager.flushQueueAsync();
            app.tubestream.extension.tracking.TrackerSyncManager.runAutoSyncIfDueAsync(getApplicationContext());
        } catch (Throwable t) {
            showStartupError(t);
        }
    }

    @Override
    public void onBackPressed() {
        if (navSearchOpen) {
            setNavSearchOpen(false);
            return;
        }
        if (instantPlayOverlay != null) {
            cancelInstantPlay();
            return;
        }
        if (activeDetails != null) {
            closeDetailsPage();
            return;
        }
        if (activeAddonCollection != null) {
            activeAddonCollection = null;
            renderActiveTab();
            return;
        }
        if (activeRowPage != null) {
            activeRowPage = null;
            renderActiveTab();
            return;
        }
        if ("telegram".equals(activeTab) && telegramHandledBack()) {
            renderActiveTab();
            return;
        }
        if ("settings".equals(activeTab) && "home".equals(settingsPage) && selectedRows != null) {
            selectedRows = null;
            renderActiveTab();
            return;
        }
        if ("settings".equals(activeTab) && "cloudstream".equals(settingsPage) && cloudStreamRepo != null) {
            openCloudStreamRepo(null);
            return;
        }
        if ("settings".equals(activeTab) && "nuvio_plugins".equals(settingsPage) && nuvioPluginRepo != null) {
            openNuvioPluginRepo(null);
            return;
        }
        if ("settings".equals(activeTab) && settingsPage != null) {
            settingsPage = null;
            renderActiveTab();
            return;
        }
        if ("search".equals(activeTab) && !lastSearchQuery.isEmpty()) {
            searchGeneration++;
            discoverGeneration++;
            if (pendingSearchRunnable != null) {
                main.removeCallbacks(pendingSearchRunnable);
                pendingSearchRunnable = null;
            }
            lastSearchQuery = "";
            renderActiveTab();
            return;
        }
        if (!"home".equals(activeTab)) {
            switchTab("home");
            return;
        }
        super.onBackPressed();
    }

    @Override
    protected void onPause() {
        super.onPause();
        if (glassChecked && libraryStore != null) libraryStore.setGlassProbe(false);
        main.removeCallbacks(heroAutoAdvance);
        main.removeCallbacks(downloadsPollRunnable);
        PosterLoader.stopAllAnimated();
        if (pendingSearchRunnable != null) {
            main.removeCallbacks(pendingSearchRunnable);
            pendingSearchRunnable = null;
        }
    }

    @Override
    protected void onDestroy() {
        app.tubestream.extension.cloudstream.CloudStreamBridge.setActivity(null);
        super.onDestroy();
        reloadGeneration++;
        searchGeneration++;
        discoverGeneration++;
        cancelInstantPlay();
        cancelActiveDetailsRequests();
        cancelActiveSearchRequests();
        main.removeCallbacks(heroAutoAdvance);
        main.removeCallbacks(downloadsPollRunnable);
        main.removeCallbacks(ptrTimeoutRunnable);
        if (pendingSearchRunnable != null) {
            main.removeCallbacks(pendingSearchRunnable);
            pendingSearchRunnable = null;
        }
        executor.shutdownNow();
        catalogExecutor.shutdownNow();
        tapExecutor.shutdownNow();
        tapFanoutPool.shutdownNow();
        streamExecutor.shutdownNow();
        streamFanoutPool.shutdownNow();
        searchExecutor.shutdownNow();
        searchFanoutPool.shutdownNow();
        manifestPool.shutdownNow();
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_DRIVE_AUTH) {
            if (resultCode != RESULT_OK || data == null) {
                driveBackupInProgress = false;
                Toast.makeText(this, "Google sign-in cancelled.", Toast.LENGTH_SHORT).show();
                if ("settings".equals(activeTab) && "account".equals(settingsPage)) renderActiveTab();
                return;
            }
            String token = app.tubestream.extension.account.GoogleDriveBackupClient.extractAccessTokenFromIntent(this, data);
            if (token == null || token.isEmpty()) {
                driveBackupInProgress = false;
                Toast.makeText(this, "Could not authorize Google Drive app folder.", Toast.LENGTH_LONG).show();
                if ("settings".equals(activeTab) && "account".equals(settingsPage)) renderActiveTab();
                return;
            }
            handleDriveAuthorized(token);
            return;
        }
        if (resultCode != RESULT_OK || data == null || data.getData() == null) return;
        Uri uri = data.getData();

        if (requestCode == REQ_EXPORT_BACKUP) {
            safeExec(() -> {
                String json = libraryStore.exportBackupJson(addonStore.getManifestUrls(), addonStore.getDisabledUrls());
                boolean ok = false;
                try (OutputStream out = getContentResolver().openOutputStream(uri)) {
                    if (out != null) {
                        out.write(json.getBytes(StandardCharsets.UTF_8));
                        out.flush();
                        ok = true;
                    }
                } catch (Throwable ignored) {}
                final boolean saved = ok;
                main.post(() -> {
                    if (isFinishing() || isDestroyed()) return;
                    Toast.makeText(
                        this,
                        saved ? "Backup exported." : "Could not write backup file.",
                        Toast.LENGTH_SHORT
                    ).show();
                });
            });
        } else if (requestCode == REQ_IMPORT_BACKUP) {
            safeExec(() -> {
                String raw = readUriBounded(uri, MAX_BACKUP_BYTES);
                boolean ok = raw != null && libraryStore.importBackupJson(raw, addonStore);
                main.post(() -> {
                    if (isFinishing() || isDestroyed()) return;
                    Toast.makeText(
                        this,
                        ok ? "Backup imported." : "Invalid or oversized backup file.",
                        Toast.LENGTH_LONG
                    ).show();
                    if (ok) reloadAddonsAndRender();
                });
            });
        } else if (requestCode == REQ_IMPORT_COLLECTIONS) {
            safeExec(() -> {
                String raw = readUriBounded(uri, MAX_BACKUP_BYTES);
                List<LibraryStore.AddonCollectionGroup> parsed =
                    LibraryStore.parseNuvioCollectionsJson(raw, "Imported Collections", "", "imported");
                if (!parsed.isEmpty()) libraryStore.addImportedCollectionGroups(parsed);
                main.post(() -> {
                    if (isFinishing() || isDestroyed()) return;
                    if (parsed.isEmpty()) {
                        Toast.makeText(this, "No valid collections found in file.", Toast.LENGTH_LONG).show();
                    } else {
                        int folders = 0;
                        for (LibraryStore.AddonCollectionGroup g : parsed) folders += g.folders.size();
                        Toast.makeText(this, "Imported " + folders + " collection covers.", Toast.LENGTH_SHORT).show();
                        renderActiveTab();
                    }
                });
            });
        }
    }

    private String readUriBounded(Uri uri, int maxBytes) {
        try (InputStream in = getContentResolver().openInputStream(uri);
             ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            if (in == null) return null;
            byte[] buf = new byte[8192];
            int total = 0;
            int n;
            while ((n = in.read(buf)) != -1) {
                total += n;
                if (total > maxBytes) return null;
                out.write(buf, 0, n);
            }
            return out.toString("UTF-8");
        } catch (Throwable t) {
            return null;
        }
    }

    /** Keeps one addon entry per installed CloudStream extension. */
    private void syncExtensionAddons() {
        List<CloudStreamExtension> installed =
            app.tubestream.extension.cloudstream.CloudStreamBridge.installedExtensions();
        Set<String> wanted = new HashSet<>();
        List<String> current = addonStore.getManifestUrls();
        for (CloudStreamExtension extension : installed) {
            String url = app.tubestream.extension.cloudstream.CloudStreamAddon.manifestUrl(extension.getInternalName());
            wanted.add(url);
            if (!current.contains(url)) addonStore.addManifestUrl(url);
            if (!extension.getEnabled()) {
                // Paused before extensions became addons: carry that over to the addon switch
                addonStore.setEnabled(url, false);
                app.tubestream.extension.cloudstream.CloudStreamBridge.setExtensionEnabled(extension.getInternalName(), true);
            }
        }
        for (String url : current) {
            if (app.tubestream.extension.cloudstream.CloudStreamAddon.isAddonUrl(url) && !wanted.contains(url)) {
                addonStore.removeManifestUrl(url);
            }
        }
    }

    private static final String ADDON_SNAPSHOT_FILE = "home_manifests.json";
    private static final String OFFLINE_ADDON_NAME = "Offline / unreachable addon";

    /** Addons as they looked last time, read without touching the network. False on a first run. */
    private boolean restoreSavedAddons() {
        List<String> urls = addonStore.getManifestUrls();
        JSONObject saved = readAddonSnapshot();
        List<LoadedAddon> restored = new ArrayList<>();
        boolean any = false;
        for (String url : urls) {
            JSONObject manifest = saved.optJSONObject(snapshotKey(url));
            if (manifest == null && !app.tubestream.extension.cloudstream.CloudStreamAddon.isAddonUrl(url)) {
                manifest = client.peekManifest(url);
            }
            if (manifest != null) any = true;
            else manifest = offlineManifest();
            restored.add(new LoadedAddon(url, manifest));
        }
        if (!any) return false;
        addons.clear();
        addons.addAll(restored);
        return true;
    }

    private JSONObject offlineManifest() {
        JSONObject manifest = new JSONObject();
        try {
            manifest.put("name", OFFLINE_ADDON_NAME);
            manifest.put("catalogs", new JSONArray());
        } catch (Throwable ignored) {}
        return manifest;
    }

    /** Addon links can carry private keys, so the snapshot stores only a hash of each. */
    private static String snapshotKey(String url) {
        return Integer.toHexString(url.hashCode());
    }

    private JSONObject readAddonSnapshot() {
        try {
            java.io.File file = new java.io.File(getFilesDir(), ADDON_SNAPSHOT_FILE);
            return new JSONObject(new String(java.nio.file.Files.readAllBytes(file.toPath()),
                java.nio.charset.StandardCharsets.UTF_8));
        } catch (Throwable t) {
            return new JSONObject();
        }
    }

    private void saveAddonSnapshot(List<LoadedAddon> loaded) {
        final List<LoadedAddon> copy = new ArrayList<>(loaded);
        safeExec(() -> {
            try {
                JSONObject previous = readAddonSnapshot();
                JSONObject next = new JSONObject();
                for (LoadedAddon addon : copy) {
                    String key = snapshotKey(addon.manifestUrl);
                    // An addon that is briefly unreachable keeps its last good copy
                    JSONObject manifest = OFFLINE_ADDON_NAME.equals(addon.manifest.optString("name"))
                        ? previous.optJSONObject(key) : addon.manifest;
                    if (manifest != null) next.put(key, manifest);
                }
                java.io.File file = new java.io.File(getFilesDir(), ADDON_SNAPSHOT_FILE);
                java.io.File temp = new java.io.File(getFilesDir(), ADDON_SNAPSHOT_FILE + ".tmp");
                java.nio.file.Files.write(temp.toPath(),
                    next.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8));
                if (!temp.renameTo(file)) temp.delete();
            } catch (Throwable ignored) {
                // next launch simply falls back to the manifest cache
            }
        });
    }

    /** Android 13+: the launch screen takes the chosen theme's colour from the next start on. */
    // ==================== OPENING SCREEN ====================

    private boolean openingOnScreen = false;
    private long openingContentSince = 0;
    private long openingReadySince = 0;

    /** Only a start from closed by the launcher icon, never a redraw or a sign-in return. */
    private boolean shouldPlayOpening(Bundle savedInstanceState) {
        Intent intent = getIntent();
        return savedInstanceState == null && intent != null
            && Intent.ACTION_MAIN.equals(intent.getAction())
            && !intent.getBooleanExtra(EXTRA_REOPEN_APPEARANCE, false)
            && libraryStore.getOpeningAnimation();
    }

    private void showOpeningScreen() {
        openingOnScreen = true;
        HostUiBridge.syncSystemBars(this, 0xFF0B0917, true);
        OpeningScreen opening = new OpeningScreen(this, this::homeReadyForOpening, () -> {
            openingOnScreen = false;
            HostUiBridge.syncSystemBars(this, bgColor, darkMode);
            if (homeFullBleed) getWindow().setStatusBarColor(Color.TRANSPARENT);
            if (!isFinishing() && !isDestroyed()) maybeRunSilentUpdateCheck();
        });
        opening.setElevation(dp(40));
        addContentView(opening, new ViewGroup.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
    }

    /**
     * Ready when nothing on screen is still a loading placeholder and the visible covers have
     * arrived. A cover that never arrives stops being waited for after a few seconds.
     */
    private boolean homeReadyForOpening() {
        if (bodyContainer == null || bodyContainer.getHeight() == 0 || bodyContainer.getChildCount() == 0) {
            return false;
        }
        PosterLoader.scheduleVisibilityCheck();
        boolean[] waiting = new boolean[2];
        findUnfinished(bodyContainer, waiting, new android.graphics.Rect());
        long now = android.os.SystemClock.uptimeMillis();
        if (waiting[0]) {
            openingContentSince = 0;
            openingReadySince = 0;
            return false;
        }
        if (openingContentSince == 0) openingContentSince = now;
        if (waiting[1] && now - openingContentSince < 3500) {
            openingReadySince = 0;
            return false;
        }
        if (openingReadySince == 0) openingReadySince = now;
        return now - openingReadySince >= 400;
    }

    /** waiting[0]: a placeholder is on screen. waiting[1]: a cover is still being fetched. */
    private void findUnfinished(View view, boolean[] waiting, android.graphics.Rect visible) {
        if (view.getVisibility() != View.VISIBLE || !view.getGlobalVisibleRect(visible)) return;
        if ("Loading".contentEquals(String.valueOf(view.getContentDescription()))) {
            waiting[0] = true;
        } else if (view instanceof ImageView && ((ImageView) view).getDrawable() == null
                && view.getTag() instanceof String && ((String) view.getTag()).startsWith("http")) {
            waiting[1] = true;
        } else if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) findUnfinished(group.getChildAt(i), waiting, visible);
        }
    }

    private void matchSplashToTheme() {
        if (android.os.Build.VERSION.SDK_INT < 33) return;
        try {
            int theme = getResources().getIdentifier(
                libraryStore.getOpeningAnimation() ? "LaunchTheme"
                    : materialMode && darkMode ? "SplashMaterialDark" : "AppTheme", "style", getPackageName());
            if (theme != 0) getSplashScreen().setSplashScreenTheme(theme);
        } catch (Throwable ignored) {}
    }

    /** Poster-shaped placeholders, for the one launch that has nothing saved yet. */
    private void showHomePlaceholders() {
        for (int row = 0; row < 3; row++) {
            bodyContainer.addView(spacer(18));
            bodyContainer.addView(skeleton(4, 116, 172, true));
        }
    }

    private void reloadAddonsAndRender() {
        reloadAddonsAndRender(false);
    }

    private void reloadAddonsAndRender(boolean alreadyDrawn) {
        final int requestId = ++reloadGeneration;
        if (addons.isEmpty()) {
            bodyContainer.removeAllViews();
            showHomePlaceholders();
        }
        final StringBuilder onScreen = new StringBuilder();
        if (alreadyDrawn) {
            for (LoadedAddon addon : addons) onScreen.append(manifestSignature(addon.manifestUrl, addon.manifest));
        }
        List<String> urls = addonStore.getManifestUrls();
        if (addonStore.consumeDecryptError() && !isFinishing() && !isDestroyed()) {
            new AlertDialog.Builder(this)
                .setTitle("Encrypted addon list unreadable")
                .setMessage("Android's encryption key for your saved addons is no longer available (for example, after restoring a backup or changing your device lock). Reset to restore Cinemeta or import a backup JSON in Settings.")
                .setPositiveButton("Reset addons", (d, w) -> {
                    addonStore.resetEncryptedStore();
                    reloadAddonsAndRender();
                })
                .setNegativeButton("Later", null)
                .show();
        }

        safeExec(() -> {
            // 1. Draw straight away from saved manifests when every addon has one
            List<LoadedAddon> saved = new ArrayList<>();
            StringBuilder savedSignature = new StringBuilder();
            for (String url : urls) {
                if (alreadyDrawn) break;
                JSONObject manifest = client.peekManifest(url);
                if (manifest == null) break;
                saved.add(new LoadedAddon(url, manifest));
                savedSignature.append(manifestSignature(url, manifest));
            }
            final boolean drewSaved = alreadyDrawn || (!urls.isEmpty() && saved.size() == urls.size());
            if (drewSaved && !alreadyDrawn) main.post(() -> applyAddons(requestId, saved, true));
            if (alreadyDrawn) savedSignature.append(onScreen);

            // 2. Refresh all addons at once, not one after another
            List<Future<StremioClient.Result<JSONObject>>> pending = new ArrayList<>();
            try {
                for (String url : urls) pending.add(manifestPool.submit(() -> client.fetchManifest(url)));
            } catch (Throwable ignored) {
                return; // screen closed
            }
            List<LoadedAddon> loaded = new ArrayList<>();
            StringBuilder signature = new StringBuilder();
            for (int i = 0; i < urls.size(); i++) {
                JSONObject manifest = null;
                try {
                    manifest = pending.get(i).get().data;
                } catch (Throwable ignored) {}
                if (manifest == null) {
                    // Keep unreachable addons in the list so Settings indices stay 1:1 with AddonStore
                    manifest = offlineManifest();
                }
                loaded.add(new LoadedAddon(urls.get(i), manifest));
                signature.append(manifestSignature(urls.get(i), manifest));
            }
            if (drewSaved && signature.toString().equals(savedSignature.toString())) {
                main.post(() -> {
                    saveAddonSnapshot(loaded);
                    finishPullToRefresh();
                });
                return;
            }
            main.post(() -> {
                applyAddons(requestId, loaded, !drewSaved);
                finishPullToRefresh();
            });
        });
    }

    private String manifestSignature(String url, JSONObject m) {
        JSONArray cats = m.optJSONArray("catalogs");
        JSONArray res = m.optJSONArray("resources");
        int colSig = (m.has("collections") ? 1 : 0) + (m.has("folders") ? 2 : 0)
            + (m.has("nuvioCollections") ? 4 : 0) + (m.has("homeCollections") ? 8 : 0)
            + (m.has("collectionGroups") ? 16 : 0) + (m.has("collectionsUrl") ? 32 : 0);
        return url + "|" + m.optString("id", "") + "|" + m.optString("name", "")
            + "|" + m.optString("version", "") + "|" + (cats != null ? cats.length() : 0)
            + "|" + (res != null ? res.length() : 0) + "|" + colSig + ";";
    }

    private static String metaIds(List<JSONObject> metas) {
        StringBuilder ids = new StringBuilder();
        for (JSONObject meta : metas) ids.append(meta.optString("id", "")).append('|');
        return ids.toString();
    }

    private String metasSignature(JSONArray metas) {
        int len = metas.length();
        if (len == 0) return "0";
        JSONObject first = metas.optJSONObject(0);
        JSONObject last = metas.optJSONObject(len - 1);
        return len + "|" + (first != null ? first.optString("id", "") : "")
            + "|" + (last != null ? last.optString("id", "") : "");
    }

    private void forceRefresh() {
        client.expireCached();
        Toast.makeText(this, "Refreshing...", Toast.LENGTH_SHORT).show();
        reloadAddonsAndRender();
    }

    private void applyAddons(int requestId, List<LoadedAddon> loaded, boolean redraw) {
        if (isFinishing() || isDestroyed() || requestId != reloadGeneration) return;
        List<String> order = addonStore.getManifestUrls();
        List<LoadedAddon> current = new ArrayList<>(loaded);
        current.removeIf(a -> !order.contains(a.manifestUrl));
        current.sort(Comparator.comparingInt(a -> order.indexOf(a.manifestUrl)));
        addons.clear();
        addons.addAll(current);
        saveAddonSnapshot(current);
        refreshAddonCollectionsAsync(requestId);
        // A background update must not wipe what the user is doing on another tab or detail view
        if (!redraw && (!"home".equals(activeTab) || activeDetails != null || activeAddonCollection != null
            || activeRowPage != null)) return;
        searchGeneration++;
        discoverGeneration++;
        // The old hero stays up until its row delivers new titles, so a refresh never blanks it
        renderActiveTab();
    }

    private void switchTab(String tab) {
        if (!"search".equals(tab)) {
            searchGeneration++;
            discoverGeneration++;
            cancelActiveSearchRequests();
            if (pendingSearchRunnable != null) {
                main.removeCallbacks(pendingSearchRunnable);
                pendingSearchRunnable = null;
            }
        }
        if (!"search".equals(tab) && navSearchOpen) {
            setNavSearchOpen(false, false);
        }
        activeTab = tab;
        cancelActiveDetailsRequests();
        activeDetails = null;
        activeAddonCollection = null;
        activeRowPage = null;
        settingsPage = null;
        setNavDockHidden(false);
        if (!"library".equals(tab)) {
            main.removeCallbacks(downloadsPollRunnable);
        }
        PosterLoader.stopAllAnimated();
        finishPullToRefresh();
        renderBottomNav();
        renderActiveTab();
    }

    private int navDockHeightPx() {
        return dp(libraryStore.getNavNarrow() ? 52 : 62);
    }

    private int navDockBottomMarginPx() {
        return dp(libraryStore.getNavNarrow() ? 10 : 12);
    }

    private int navBodyBottomPadPx(boolean isDetails) {
        return navDockHeightPx() + navDockBottomMarginPx() + dp(isDetails ? 22 : 20);
    }

    private void updateNavOverlayInsets() {
        int dockClearance = navDockHeightPx() + navDockBottomMarginPx();
        if (sourceButton != null && sourceButton.getLayoutParams() instanceof FrameLayout.LayoutParams) {
            FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) sourceButton.getLayoutParams();
            int target = dockClearance + dp(10);
            if (lp.bottomMargin != target) {
                lp.bottomMargin = target;
                sourceButton.setLayoutParams(lp);
            }
        }
        if (selectBar != null && selectBar.getLayoutParams() instanceof FrameLayout.LayoutParams) {
            FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) selectBar.getLayoutParams();
            int target = dockClearance + dp(8);
            if (lp.bottomMargin != target) {
                lp.bottomMargin = target;
                selectBar.setLayoutParams(lp);
            }
        }
        if (bodyContainer != null) {
            bodyContainer.setPadding(
                bodyContainer.getPaddingLeft(),
                bodyContainer.getPaddingTop(),
                bodyContainer.getPaddingRight(),
                activeDetails != null ? 0 : navBodyBottomPadPx(false)
            );
        }
    }

    private void setNavDockHidden(boolean hidden) {
        if (navDockContainer == null) return;
        if (hidden && navSearchOpen) return;
        if (navHiddenByScroll == hidden) return;
        navHiddenByScroll = hidden;
        int shift = hidden ? (navDockHeightPx() + navDockBottomMarginPx() + dp(28)) : 0;
        navDockContainer.animate().cancel();
        navDockContainer.animate()
            .translationY(shift)
            .alpha(hidden ? 0f : 1f)
            .setDuration(hidden ? 220L : 260L)
            .setInterpolator(new PathInterpolator(0.22f, 1f, 0.36f, 1f))
            .start();
        if (navDockScrim != null) {
            navDockScrim.animate().cancel();
            navDockScrim.animate()
                .alpha(hidden ? 0f : 1f)
                .setDuration(hidden ? 220L : 260L)
                .setInterpolator(new PathInterpolator(0.22f, 1f, 0.36f, 1f))
                .start();
        }
    }

    private void updateNavDockOnScroll(int scrollY) {
        if (!libraryStore.getNavAutoHideScroll() || navSearchOpen) {
            lastNavScrollY = scrollY;
            if (navHiddenByScroll) setNavDockHidden(false);
            return;
        }
        int delta = scrollY - lastNavScrollY;
        if (scrollY <= dp(16)) {
            setNavDockHidden(false);
            lastNavScrollY = scrollY;
            return;
        }
        if (delta > dp(10)) {
            setNavDockHidden(true);
            lastNavScrollY = scrollY;
        } else if (delta < -dp(8)) {
            setNavDockHidden(false);
            lastNavScrollY = scrollY;
        }
    }

    private void buildFloatingNavDock(FrameLayout parent) {
        navDockContainer = new LinearLayout(this);
        navDockContainer.setOrientation(LinearLayout.VERTICAL);
        navDockContainer.setGravity(Gravity.CENTER_HORIZONTAL);
        navDockContainer.setClipChildren(false);
        navDockContainer.setClipToPadding(false);

        // Floating liquid-glass search pill directly above the dock (matches HTML mockup)
        navSearchPill = new LinearLayout(this);
        navSearchPill.setOrientation(LinearLayout.HORIZONTAL);
        navSearchPill.setGravity(Gravity.CENTER_VERTICAL);
        navSearchPill.setPadding(dp(14), dp(4), dp(8), dp(4));
        navSearchPill.setVisibility(View.GONE);
        navSearchPill.setAlpha(0f);
        navSearchPill.setTranslationY(dp(10));
        navSearchPill.setElevation(dp(12));

        navSearchIcon = new ImageView(this);
        navSearchIcon.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        navSearchPill.addView(navSearchIcon, new LinearLayout.LayoutParams(dp(18), dp(18)));

        navSearchInput = new EditText(this);
        navSearchInput.setHint("Search movies, series...");
        navSearchInput.setSingleLine(true);
        navSearchInput.setImeOptions(EditorInfo.IME_ACTION_SEARCH);
        navSearchInput.setTextSize(14f);
        navSearchInput.setBackgroundColor(Color.TRANSPARENT);
        navSearchInput.setPadding(dp(10), 0, dp(8), 0);
        LinearLayout.LayoutParams inLp = new LinearLayout.LayoutParams(0, dp(38), 1f);
        navSearchPill.addView(navSearchInput, inLp);

        navSearchClose = new TextView(this);
        navSearchClose.setText("×");
        navSearchClose.setTextSize(17f);
        navSearchClose.setGravity(Gravity.CENTER);
        navSearchClose.setIncludeFontPadding(false);
        navSearchClose.setContentDescription("Close search");
        navSearchClose.setOnClickListener(v -> setNavSearchOpen(false));
        navSearchPill.addView(navSearchClose, new LinearLayout.LayoutParams(dp(28), dp(28)));

        navSearchInput.setOnEditorActionListener((v, actionId, event) -> {
            if (actionId == EditorInfo.IME_ACTION_SEARCH || actionId == EditorInfo.IME_ACTION_DONE) {
                triggerNavSearch(navSearchInput.getText().toString().trim(), true);
                return true;
            }
            return false;
        });

        navSearchInput.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}
            @Override
            public void afterTextChanged(Editable s) {
                if (navSearchSuppressWatcher || !navSearchOpen) return;
                if (navSearchDebounceRunnable != null) {
                    main.removeCallbacks(navSearchDebounceRunnable);
                    navSearchDebounceRunnable = null;
                }
                final String q = s.toString().trim();
                navSearchDebounceRunnable = () -> {
                    if (!navSearchOpen || q.length() == 1) return;
                    triggerNavSearch(q, false);
                };
                main.postDelayed(navSearchDebounceRunnable, 380L);
            }
        });

        LinearLayout.LayoutParams spLp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, dp(48));
        spLp.bottomMargin = dp(10);
        navDockContainer.addView(navSearchPill, spLp);

        // Main dock row: floating glass tab pill + detached circular Search FAB
        bottomNav = new LinearLayout(this);
        bottomNav.setOrientation(LinearLayout.HORIZONTAL);
        bottomNav.setGravity(Gravity.CENTER_VERTICAL);
        bottomNav.setClipChildren(false);
        bottomNav.setClipToPadding(false);

        navTabPill = new LinearLayout(this);
        navTabPill.setOrientation(LinearLayout.HORIZONTAL);
        navTabPill.setGravity(Gravity.CENTER_VERTICAL);
        navTabPill.setElevation(dp(12));
        navTabPill.setClipChildren(false);
        bottomNav.addView(navTabPill, new LinearLayout.LayoutParams(0, navDockHeightPx(), 1f));

        navSearchFab = new FrameLayout(this);
        navSearchFab.setElevation(dp(12));
        navSearchFab.setContentDescription("Search");
        navSearchFab.setOnClickListener(v -> setNavSearchOpen(!navSearchOpen));
        navSearchFabIcon = new ImageView(this);
        navSearchFabIcon.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        navSearchFab.addView(navSearchFabIcon, new FrameLayout.LayoutParams(dp(22), dp(22), Gravity.CENTER));
        LinearLayout.LayoutParams fabLp = new LinearLayout.LayoutParams(navDockHeightPx(), navDockHeightPx());
        fabLp.setMarginStart(dp(10));
        bottomNav.addView(navSearchFab, fabLp);

        navDockContainer.addView(bottomNav, new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        navDockScrim = new View(this);
        navDockScrim.setClickable(false);
        navDockScrim.setFocusable(false);
        navDockScrim.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        parent.addView(navDockScrim, new FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, dp(104), Gravity.BOTTOM));

        FrameLayout.LayoutParams dockLp = new FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM);
        int hMargin = dp(isTabletWidth() ? 24 : 12);
        dockLp.setMargins(hMargin, 0, hMargin, navDockBottomMarginPx());
        parent.addView(navDockContainer, dockLp);

        // The window doesn't always resize for the keyboard (full-bleed Home), so lift the dock ourselves
        getWindow().setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        parent.getViewTreeObserver().addOnGlobalLayoutListener(this::liftSearchAboveKeyboard);

        if (libraryStore.getGlassProbe()) {
            libraryStore.setNavBlur(false);
            libraryStore.setGlassProbe(false);
            Toast.makeText(this, "Frosted glass was turned off because the app closed while drawing it.", Toast.LENGTH_LONG).show();
        }
        parent.getViewTreeObserver().addOnGlobalLayoutListener(() -> main.post(this::redrawGlass));
        parent.getViewTreeObserver().addOnPreDrawListener(() -> {
            refreshGlass();
            return true;
        });
    }

    private void liftSearchAboveKeyboard() {
        if (navDockContainer == null || bottomNav == null) return;
        if (!(navDockContainer.getParent() instanceof View)) return;
        int keyboardTop = keyboardTopOnScreen();
        boolean typing = keyboardTop > 0;
        // The tabs never ride on top of the keyboard; only the search field does
        int dockRow = typing ? View.GONE : View.VISIBLE;
        if (bottomNav.getVisibility() != dockRow) bottomNav.setVisibility(dockRow);
        if (navDockScrim != null && navDockScrim.getVisibility() != dockRow) navDockScrim.setVisibility(dockRow);
        int margin = navDockBottomMarginPx();
        if (typing) {
            View parent = (View) navDockContainer.getParent();
            int[] location = new int[2];
            parent.getLocationOnScreen(location);
            // Zero when the window already shrank to fit the keyboard
            margin = Math.max(0, location[1] + parent.getHeight() - keyboardTop);
        }
        FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) navDockContainer.getLayoutParams();
        if (lp.bottomMargin != margin) {
            lp.bottomMargin = margin;
            navDockContainer.setLayoutParams(lp);
        }
    }

    /** 0 while the keyboard is closed. */
    private int keyboardTopOnScreen() {
        View decor = getWindow().getDecorView();
        if (android.os.Build.VERSION.SDK_INT >= 30) {
            WindowInsets insets = decor.getRootWindowInsets();
            if (insets != null && insets.isVisible(WindowInsets.Type.ime())) {
                int[] location = new int[2];
                decor.getLocationOnScreen(location);
                return location[1] + decor.getHeight() - insets.getInsets(WindowInsets.Type.ime()).bottom;
            }
        }
        android.graphics.Rect visible = new android.graphics.Rect();
        decor.getWindowVisibleDisplayFrame(visible);
        return decor.getRootView().getHeight() - visible.bottom > dp(120) ? visible.bottom : 0;
    }

    private void triggerNavSearch(String q, boolean hideIme) {
        if (navSearchDebounceRunnable != null) {
            main.removeCallbacks(navSearchDebounceRunnable);
            navSearchDebounceRunnable = null;
        }
        if (hideIme && navSearchInput != null) hideKeyboard(navSearchInput);
        if (hideIme && !q.isEmpty()) libraryStore.addRecentSearch(q);
        boolean wasSearch = "search".equals(activeTab) && activeDetails == null
            && activeAddonCollection == null && activeRowPage == null;
        lastSearchQuery = q;
        if (!wasSearch) {
            activeTab = "search";
            cancelActiveDetailsRequests();
            activeDetails = null;
            activeAddonCollection = null;
            activeRowPage = null;
            settingsPage = null;
            renderBottomNav();
        }
        renderActiveTab();
    }

    private void setNavSearchOpen(boolean open) {
        setNavSearchOpen(open, true);
    }

    private void setNavSearchOpen(boolean open, boolean refreshSearchView) {
        if (navSearchPill == null || navSearchFab == null) return;
        if (open && libraryStore.getNavHideSearch()) return;
        if (navSearchOpen == open) return;
        navSearchOpen = open;
        if (sourceButton != null) {
            if (open) {
                sourceButtonWasShown = sourceButton.getVisibility() == View.VISIBLE;
                sourceButton.setVisibility(View.GONE);
            } else {
                if (sourceButtonWasShown && "home".equals(activeTab)) sourceButton.setVisibility(View.VISIBLE);
                sourceButtonWasShown = false;
                main.post(this::liftSearchAboveKeyboard);
            }
        }
        if (navSearchDebounceRunnable != null) {
            main.removeCallbacks(navSearchDebounceRunnable);
            navSearchDebounceRunnable = null;
        }
        if (open) {
            setNavDockHidden(false);
            navSearchSuppressWatcher = true;
            if (navSearchInput != null) {
                navSearchInput.setText(lastSearchQuery);
                navSearchInput.setSelection(lastSearchQuery.length());
            }
            navSearchSuppressWatcher = false;
            if (refreshSearchView && "search".equals(activeTab) && activeDetails == null) renderActiveTab();
            navSearchPill.setVisibility(View.VISIBLE);
            navSearchPill.animate().cancel();
            navSearchPill.animate()
                .alpha(1f)
                .translationY(0f)
                .scaleX(1f)
                .scaleY(1f)
                .setDuration(240L)
                .setInterpolator(new PathInterpolator(0.22f, 1f, 0.36f, 1f))
                .start();
            renderBottomNav();
            main.postDelayed(() -> {
                if (navSearchOpen && navSearchInput != null) {
                    navSearchInput.requestFocus();
                    try {
                        InputMethodManager imm = (InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE);
                        if (imm != null) imm.showSoftInput(navSearchInput, InputMethodManager.SHOW_IMPLICIT);
                    } catch (Throwable ignored) {}
                }
            }, 130L);
        } else {
            if (navSearchInput != null) hideKeyboard(navSearchInput);
            navSearchPill.animate().cancel();
            navSearchPill.animate()
                .alpha(0f)
                .translationY(dp(10))
                .setDuration(180L)
                .withEndAction(() -> {
                    if (!navSearchOpen && navSearchPill != null) {
                        navSearchPill.setVisibility(View.GONE);
                    }
                })
                .start();
            renderBottomNav();
            if (refreshSearchView && "search".equals(activeTab)) {
                renderActiveTab();
            }
        }
    }

    /** Glass for a whole bar: tint over a live blur of the page, plus a soft shadow. */
    private void styleGlassBar(View bar, float radius, boolean searching) {
        Drawable glass = createLiquidGlassBg(radius, false, searching);
        boolean frost = libraryStore.getNavTranslucent() && libraryStore.getNavBlur()
            && android.os.Build.VERSION.SDK_INT >= 31 && bodyContainer != null;
        if (frost) {
            String strength = libraryStore.getNavBlurStrength();
            float blur = dp("light".equals(strength) ? 8 : "strong".equals(strength) ? 26 : 16);
            glass = new GlassBackdrop(bar, bodyContainer, glass, radius, blur, bgColor, this::guardFirstBlur);
        }
        bar.setBackground(glass);
        bar.setElevation(dp("off".equals(libraryStore.getNavGloss()) ? 8 : 14));
        if (android.os.Build.VERSION.SDK_INT >= 28) {
            int shadow = libraryStore.getNavGlow() ? accentColor : Color.BLACK;
            bar.setOutlineSpotShadowColor(shadow);
            bar.setOutlineAmbientShadowColor(shadow);
        }
    }

    private void guardFirstBlur() {
        if (glassChecked) return;
        glassChecked = true;
        libraryStore.setGlassProbe(true);
        main.postDelayed(() -> libraryStore.setGlassProbe(false), 1500L);
    }

    /** Redraws the blur only when the page behind a bar, or the bar itself, has moved. */
    private void refreshGlass() {
        if (bodyContainer == null || navTabPill == null) return;
        int[] at = new int[2];
        int signature = bodyContainer.getHeight();
        for (View view : new View[]{bodyContainer, navTabPill, navSearchPill, navSearchFab}) {
            if (view == null) continue;
            view.getLocationInWindow(at);
            signature = 31 * (31 * signature + at[0]) + at[1];
        }
        if (signature == glassSignature) return;
        glassSignature = signature;
        redrawGlass();
    }

    private void redrawGlass() {
        for (View view : new View[]{navTabPill, navSearchPill, navSearchFab}) {
            if (view != null && view.getBackground() instanceof GlassBackdrop) view.getBackground().invalidateSelf();
        }
    }

    private void attachPressShrink(View view) {
        if (!libraryStore.getNavMotion()) {
            view.setOnTouchListener(null);
            return;
        }
        view.setOnTouchListener((v, event) -> {
            int action = event.getActionMasked();
            if (action == MotionEvent.ACTION_DOWN) {
                v.animate().scaleX(0.92f).scaleY(0.92f).setDuration(90L).start();
            } else if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
                v.animate().scaleX(1f).scaleY(1f).setDuration(180L).start();
            }
            return false; // the click still goes through
        });
    }

    private Drawable createLiquidGlassBg(float radiusPx, boolean isActivePill, boolean isSearchOpen) {
        boolean translucent = libraryStore.getNavTranslucent();
        boolean blurOn = libraryStore.getNavBlur();
        String tintMode = libraryStore.getNavTintMode();
        String opacity = libraryStore.getNavOpacity();
        String pillStyle = libraryStore.getNavPillStyle();

        boolean useDarkGlass = "dark".equals(tintMode) || darkMode;
        // With real blur behind it the tint can be much thinner
        boolean frosted = translucent && blurOn && android.os.Build.VERSION.SDK_INT >= 31;
        String gloss = libraryStore.getNavGloss();
        final int sheen = "off".equals(gloss) ? 0 : "strong".equals(gloss) ? 72 : 34;
        final boolean glow = libraryStore.getNavGlow() && (isActivePill || isSearchOpen);
        final int glowColor = accentColor;
        int alphaBase;
        if (!translucent) {
            alphaBase = 255;
        } else if (frosted) {
            alphaBase = "subtle".equals(opacity) ? (useDarkGlass ? 76 : 112)
                : "solid".equals(opacity) ? (useDarkGlass ? 178 : 206) : (useDarkGlass ? 122 : 158);
        } else if ("subtle".equals(opacity)) {
            alphaBase = useDarkGlass ? (blurOn ? 118 : 96) : (blurOn ? 168 : 142);
        } else if ("solid".equals(opacity)) {
            alphaBase = useDarkGlass ? (blurOn ? 228 : 212) : (blurOn ? 236 : 222);
        } else {
            // balanced (default)
            alphaBase = useDarkGlass ? (blurOn ? 182 : 162) : (blurOn ? 210 : 188);
        }

        final int topColor;
        final int botColor;
        final int rimStart;
        final int rimMid;
        final int rimEnd;
        final int topHighlight;

        if (isActivePill) {
            if ("accent".equals(pillStyle)) {
                int r = Color.red(accentColor);
                int g = Color.green(accentColor);
                int b = Color.blue(accentColor);
                int aTop = translucent ? 232 : 255;
                int aBot = translucent ? 196 : 255;
                topColor = Color.argb(aTop, Math.min(255, r + 24), Math.min(255, g + 24), Math.min(255, b + 24));
                botColor = Color.argb(aBot, Math.max(0, r - 12), Math.max(0, g - 12), Math.max(0, b - 12));
                rimStart = Color.argb(170, 255, 255, 255);
                rimMid = Color.argb(46, 255, 255, 255);
                rimEnd = Color.argb(105, 255, 255, 255);
                topHighlight = Color.argb(135, 255, 255, 255);
            } else if (useDarkGlass) {
                topColor = Color.argb(translucent ? 76 : 255, translucent ? 255 : 46, translucent ? 255 : 49, translucent ? 255 : 60);
                botColor = Color.argb(translucent ? 36 : 255, translucent ? 255 : 36, translucent ? 255 : 38, translucent ? 255 : 48);
                rimStart = Color.argb(145, 255, 255, 255);
                rimMid = Color.argb(38, 255, 255, 255);
                rimEnd = Color.argb(85, 255, 255, 255);
                topHighlight = Color.argb(145, 255, 255, 255);
            } else {
                topColor = Color.argb(translucent ? 232 : 255, 255, 255, 255);
                botColor = Color.argb(translucent ? 185 : 255, 240, 243, 250);
                rimStart = Color.argb(210, 255, 255, 255);
                rimMid = Color.argb(60, 0, 0, 0);
                rimEnd = Color.argb(130, 255, 255, 255);
                topHighlight = Color.argb(215, 255, 255, 255);
            }
        } else {
            if (!translucent) {
                int base = useDarkGlass ? (darkMode ? surfaceColor : Color.parseColor("#181A22")) : surfaceColor;
                topColor = base;
                botColor = base;
                rimStart = useDarkGlass ? Color.argb(56, 255, 255, 255) : dividerColor;
                rimMid = useDarkGlass ? Color.argb(30, 255, 255, 255) : dividerColor;
                rimEnd = useDarkGlass ? Color.argb(46, 255, 255, 255) : dividerColor;
                topHighlight = Color.TRANSPARENT;
            } else if (useDarkGlass) {
                int boost = isSearchOpen ? 26 : 0;
                int topA = Math.min(242, alphaBase + (isSearchOpen ? 24 : 0));
                int botA = Math.max(60, alphaBase - 28 + (isSearchOpen ? 18 : 0));
                topColor = Color.argb(topA, 32 + boost, 35 + boost, 46 + boost);
                botColor = Color.argb(botA, 16 + boost / 2, 18 + boost / 2, 26 + boost / 2);
                rimStart = Color.argb(isSearchOpen ? 180 : 148, 255, 255, 255);
                rimMid = Color.argb(36, 255, 255, 255);
                rimEnd = Color.argb(92, 255, 255, 255);
                topHighlight = Color.argb(blurOn ? 115 : 78, 255, 255, 255);
            } else {
                int topA = Math.min(245, alphaBase + (isSearchOpen ? 18 : 0));
                int botA = Math.max(90, alphaBase - 22 + (isSearchOpen ? 14 : 0));
                topColor = Color.argb(topA, 255, 255, 255);
                botColor = Color.argb(botA, 236, 240, 248);
                rimStart = Color.argb(210, 255, 255, 255);
                rimMid = Color.argb(42, 15, 23, 42);
                rimEnd = Color.argb(140, 255, 255, 255);
                topHighlight = Color.argb(185, 255, 255, 255);
            }
        }

        final float strokeW = dp(1);
        return new Drawable() {
            private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
            private final Paint strokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
            private final Paint specPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
            private final RectF rect = new RectF();

            @Override
            public void draw(Canvas canvas) {
                android.graphics.Rect b = getBounds();
                if (b.isEmpty()) return;
                float inset = strokeW * 0.5f;
                rect.set(b.left + inset, b.top + inset, b.right - inset, b.bottom - inset);
                float r = Math.min(radiusPx, Math.min(rect.width(), rect.height()) * 0.5f);

                fillPaint.setShader(new LinearGradient(
                    rect.left, rect.top, rect.left, rect.bottom,
                    topColor, botColor, Shader.TileMode.CLAMP
                ));
                canvas.drawRoundRect(rect, r, r, fillPaint);

                if (glow) {
                    // Theme colour welling up from the bottom edge
                    fillPaint.setShader(new android.graphics.RadialGradient(
                        rect.centerX(), rect.bottom, Math.max(1f, rect.width() * 0.6f),
                        Color.argb(isActivePill ? 120 : 70, Color.red(glowColor), Color.green(glowColor), Color.blue(glowColor)),
                        Color.TRANSPARENT, Shader.TileMode.CLAMP));
                    canvas.drawRoundRect(rect, r, r, fillPaint);
                }
                if (sheen > 0) {
                    fillPaint.setShader(new LinearGradient(
                        rect.left, rect.top, rect.left, rect.top + rect.height() * 0.55f,
                        Color.argb(sheen, 255, 255, 255), Color.TRANSPARENT, Shader.TileMode.CLAMP));
                    canvas.drawRoundRect(rect, r, r, fillPaint);
                }

                if (Color.alpha(topHighlight) > 0 && rect.width() > r * 1.4f) {
                    specPaint.setStyle(Paint.Style.STROKE);
                    specPaint.setStrokeWidth(Math.max(1f, strokeW * 0.9f));
                    float insetH = Math.max(r * 0.55f, dp(12));
                    specPaint.setShader(new LinearGradient(
                        rect.left + insetH, rect.top + strokeW,
                        rect.right - insetH, rect.top + strokeW,
                        new int[]{Color.TRANSPARENT, topHighlight, Color.TRANSPARENT},
                        new float[]{0f, 0.5f, 1f},
                        Shader.TileMode.CLAMP
                    ));
                    canvas.drawLine(
                        rect.left + insetH, rect.top + strokeW,
                        rect.right - insetH, rect.top + strokeW,
                        specPaint
                    );
                }

                strokePaint.setStyle(Paint.Style.STROKE);
                strokePaint.setStrokeWidth(strokeW);
                strokePaint.setShader(new LinearGradient(
                    rect.left, rect.top, rect.right, rect.bottom,
                    new int[]{rimStart, rimMid, rimEnd},
                    new float[]{0f, 0.52f, 1f},
                    Shader.TileMode.CLAMP
                ));
                canvas.drawRoundRect(rect, r, r, strokePaint);
            }

            @Override public void setAlpha(int alpha) {}
            @Override public void setColorFilter(ColorFilter colorFilter) {}
            @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
        };
    }

    // Floating liquid glass dock: Home · Telegram · Library · Settings + detached Search FAB
    private void renderBottomNav() {
        if (bottomNav == null || navTabPill == null) return;
        boolean hideTelegram = libraryStore.getNavHideTelegram();
        boolean hideLibrary = libraryStore.getNavHideLibrary();
        boolean hideSearch = libraryStore.getNavHideSearch();
        boolean narrow = libraryStore.getNavNarrow();
        String labelMode = libraryStore.getNavLabelMode();
        String pillStyle = libraryStore.getNavPillStyle();
        boolean useDarkGlass = "dark".equals(libraryStore.getNavTintMode()) || darkMode;

        // Redirect safely if the currently active tab gets hidden
        if (("telegram".equals(activeTab) && hideTelegram)
                || ("library".equals(activeTab) && hideLibrary)) {
            activeTab = "home";
            settingsPage = null;
            main.post(this::renderActiveTab);
        }
        if (hideSearch && navSearchOpen) {
            navSearchOpen = false;
            if (navSearchPill != null) navSearchPill.setVisibility(View.GONE);
        }

        int dockH = navDockHeightPx();
        int padDock = dp(narrow ? 4 : 6);
        int innerH = dockH - padDock * 2;
        int hMargin = dp(isTabletWidth() ? 24 : (narrow ? 10 : 12));
        if (navDockContainer != null && navDockContainer.getLayoutParams() instanceof FrameLayout.LayoutParams) {
            FrameLayout.LayoutParams dockLp = (FrameLayout.LayoutParams) navDockContainer.getLayoutParams();
            dockLp.setMargins(hMargin, 0, hMargin, navDockBottomMarginPx());
            navDockContainer.setLayoutParams(dockLp);
        }
        if (navDockScrim != null) {
            GradientDrawable scrimBg = new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                new int[] { Color.TRANSPARENT, withAlpha(bgColor, 208), withAlpha(bgColor, 248) }
            );
            navDockScrim.setBackground(scrimBg);
        }

        // Restyle main tab pill
        if (navTabPill.getLayoutParams() instanceof LinearLayout.LayoutParams) {
            LinearLayout.LayoutParams tplp = (LinearLayout.LayoutParams) navTabPill.getLayoutParams();
            tplp.height = dockH;
            navTabPill.setLayoutParams(tplp);
        }
        navTabPill.setPadding(padDock, padDock, padDock, padDock);
        styleGlassBar(navTabPill, dockH * 0.5f, false);

        int fgPrimary = useDarkGlass ? Color.WHITE : Color.parseColor("#11131A");
        int fgMuted = useDarkGlass ? Color.argb(182, 226, 230, 242) : Color.argb(168, 30, 36, 52);
        int fgActive = "accent".equals(pillStyle) ? onAccentColor : fgPrimary;

        // Restyle detached Search FAB
        if (navSearchFab != null) {
            navSearchFab.setVisibility(hideSearch ? View.GONE : View.VISIBLE);
            if (navSearchFab.getLayoutParams() instanceof LinearLayout.LayoutParams) {
                LinearLayout.LayoutParams fabLp = (LinearLayout.LayoutParams) navSearchFab.getLayoutParams();
                fabLp.width = dockH;
                fabLp.height = dockH;
                fabLp.setMarginStart(dp(narrow ? 7 : 10));
                navSearchFab.setLayoutParams(fabLp);
            }
            styleGlassBar(navSearchFab, dockH * 0.5f, navSearchOpen);
            attachPressShrink(navSearchFab);
            if (navSearchFabIcon != null) {
                navSearchFabIcon.setImageDrawable(UiIcons.get("search", fgPrimary));
            }
        }

        // Restyle floating search pill
        if (navSearchPill != null) {
            styleGlassBar(navSearchPill, dp(24), true);
            if (navSearchIcon != null) {
                navSearchIcon.setImageDrawable(UiIcons.get("search", useDarkGlass ? Color.argb(220, 255, 255, 255) : fgPrimary));
            }
            if (navSearchInput != null) {
                navSearchInput.setTextColor(fgPrimary);
                navSearchInput.setHintTextColor(useDarkGlass ? Color.argb(145, 235, 238, 250) : Color.argb(135, 30, 36, 52));
            }
            if (navSearchClose != null) {
                navSearchClose.setTextColor(fgPrimary);
                navSearchClose.setBackground(roundedBg(
                    useDarkGlass ? Color.argb(38, 255, 255, 255) : Color.argb(24, 0, 0, 0),
                    14, 0, 0
                ));
            }
        }

        // Build tab list (Home & Settings pinned visible)
        List<String[]> tabs = new ArrayList<>();
        tabs.add(new String[]{"home", "Home", "home", "home_fill"});
        if (!hideTelegram) tabs.add(new String[]{"telegram", "Telegram", "cloud", "cloud_fill"});
        if (!hideLibrary) tabs.add(new String[]{"library", "Library", "bookmark", "bookmark_fill"});
        tabs.add(new String[]{"settings", "Settings", "settings", "settings_fill"});

        boolean changed = lastNavTab != null && !lastNavTab.equals(activeTab);
        lastNavTab = activeTab;
        float previousLeft = -1f;
        float previousWidth = 0f;
        for (int i = 0; i < navTabPill.getChildCount(); i++) {
            View old = navTabPill.getChildAt(i);
            if (old.getBackground() instanceof SlidingHighlight && old.getWidth() > 0) {
                previousLeft = old.getLeft();
                previousWidth = old.getWidth();
            }
        }
        final float slideLeft = previousLeft;
        final float slideWidth = previousWidth;
        navTabPill.removeAllViews();

        for (int i = 0; i < tabs.size(); i++) {
            final String[] tab = tabs.get(i);
            final String target = tab[0];
            boolean active = target.equals(activeTab);
            boolean showLabel = "show".equals(labelMode) || ("active".equals(labelMode) && active);

            FrameLayout wrapper = new FrameLayout(this);
            wrapper.setContentDescription(tab[1]);
            wrapper.setClickable(true);
            wrapper.setFocusable(true);
            if (active) {
                SlidingHighlight highlight = new SlidingHighlight(createLiquidGlassBg(innerH * 0.5f, true, false));
                wrapper.setBackground(highlight);
                if (changed && slideLeft >= 0f && libraryStore.getNavMotion()) {
                    wrapper.getViewTreeObserver().addOnPreDrawListener(new android.view.ViewTreeObserver.OnPreDrawListener() {
                        @Override
                        public boolean onPreDraw() {
                            wrapper.getViewTreeObserver().removeOnPreDrawListener(this);
                            highlight.slideFrom(slideLeft - wrapper.getLeft(), slideWidth - wrapper.getWidth());
                            return true;
                        }
                    });
                }
            } else {
                HostUiBridge.applyBoundedRipple(wrapper);
            }

            LinearLayout content = new LinearLayout(this);
            content.setGravity(Gravity.CENTER);
            content.setOrientation(active && showLabel ? LinearLayout.HORIZONTAL : LinearLayout.VERTICAL);
            content.setPadding(dp(active ? (narrow ? 8 : 11) : (narrow ? 3 : 5)), 0,
                dp(active ? (narrow ? 8 : 11) : (narrow ? 3 : 5)), 0);

            int iconSize = dp(narrow ? 19 : 21);
            ImageView icon = new ImageView(this);
            icon.setImageDrawable(UiIcons.get(active ? tab[3] : tab[2], active ? fgActive : fgMuted));
            content.addView(icon, new LinearLayout.LayoutParams(iconSize, iconSize));

            if (showLabel) {
                TextView text = label(tab[1], 10, active, active ? fgActive : fgMuted);
                // Half sizes, which label() can't take
                text.setTextSize(active ? (narrow ? 11.5f : 12.5f) : (narrow ? 9f : 10f));
                text.setIncludeFontPadding(false);
                text.setSingleLine(true);
                text.setEllipsize(TextUtils.TruncateAt.END);
                if (active) {
                    text.setPadding(dp(narrow ? 5 : 6), 0, 0, 0);
                } else {
                    text.setPadding(0, dp(2), 0, 0);
                }
                content.addView(text);
            }

            wrapper.addView(content, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT, Gravity.CENTER));

            if ("settings".equals(target) && pendingUpdateInfo != null) {
                View dot = new View(this);
                dot.setBackground(roundedBg(accentColor, 4, 0, 0));
                FrameLayout.LayoutParams dlp = new FrameLayout.LayoutParams(dp(7), dp(7), Gravity.TOP | Gravity.END);
                dlp.setMargins(0, dp(narrow ? 5 : 7), dp(narrow ? 8 : 11), 0);
                wrapper.addView(dot, dlp);
            }

            wrapper.setOnClickListener(v -> {
                if (target.equals(activeTab) && activeDetails == null && activeAddonCollection == null
                        && activeRowPage == null && settingsPage == null) {
                    if (mainScroll != null) mainScroll.smoothScrollTo(0, 0);
                    setNavDockHidden(false);
                } else {
                    switchTab(target);
                }
            });

            attachPressShrink(wrapper);
            float weight = (active && showLabel) ? (tabs.size() >= 4 ? 1.5f : 1.38f) : 1f;
            LinearLayout.LayoutParams cellLp = new LinearLayout.LayoutParams(0, innerH, weight);
            if (i > 0) cellLp.setMarginStart(dp(narrow ? 2 : 3));
            navTabPill.addView(wrapper, cellLp);
        }

        applyTypographyToTree(navTabPill);
        updateNavOverlayInsets();
    }

    private boolean isPullToRefreshEnabled() {
        // The details card uses the downward pull itself
        return activeDetails == null && activeAddonCollection == null && activeRowPage == null
            && "home".equals(activeTab) && !addons.isEmpty();
    }

    private void startPullToRefresh() {
        if (ptrRefreshing || ptrIndicator == null) return;
        ptrRefreshing = true;
        ptrIndicator.setVisibility(View.VISIBLE);
        ptrIndicator.animate().cancel();
        ptrIndicator.animate().translationY(dp(16)).alpha(1f).setDuration(180).start();
        if (ptrArrow != null) ptrArrow.setVisibility(View.GONE);
        if (ptrSpinner != null) {
            ptrSpinner.setIndeterminateTintList(ColorStateList.valueOf(accentColor));
            ptrSpinner.setVisibility(View.VISIBLE);
        }
        main.removeCallbacks(ptrTimeoutRunnable);
        main.postDelayed(ptrTimeoutRunnable, 6000L);

        if (activeDetails != null) {
            DetailsPageState st = activeDetails;
            StremioClient.clearStreamCache();
            if ("series".equals(st.type) && st.selectedVideoId == null) {
                startDetailsMetaLoad(st, detailsGeneration);
            } else {
                startDetailsStreamLoad(st, detailsGeneration);
            }
        } else {
            client.expireCached();
            reloadAddonsAndRender();
        }
    }

    private void finishPullToRefresh() {
        main.removeCallbacks(ptrTimeoutRunnable);
        if (!ptrRefreshing && (ptrIndicator == null || ptrIndicator.getVisibility() == View.GONE)) return;
        ptrRefreshing = false;
        if (ptrSpinner != null) ptrSpinner.setVisibility(View.GONE);
        if (ptrArrow != null) {
            ptrArrow.setVisibility(View.VISIBLE);
            ptrArrow.setColorFilter(textSecondary);
            ptrArrow.setRotation(0f);
        }
        if (ptrIndicator != null) {
            ptrIndicator.animate().cancel();
            ptrIndicator.animate()
                .translationY(-dp(48))
                .alpha(0f)
                .setDuration(200)
                .withEndAction(() -> {
                    if (!ptrRefreshing && ptrIndicator != null) {
                        ptrIndicator.setVisibility(View.GONE);
                    }
                })
                .start();
        }
    }

    private void resetPtrIndicator() {
        if (ptrRefreshing || ptrIndicator == null) return;
        ptrIndicator.animate().cancel();
        ptrIndicator.animate()
            .translationY(-dp(48))
            .alpha(0f)
            .setDuration(180)
            .withEndAction(() -> {
                if (!ptrRefreshing && ptrIndicator != null) {
                    ptrIndicator.setVisibility(View.GONE);
                }
            })
            .start();
    }

    private final class PullRefreshScrollView extends ScrollView {
        private final int touchSlop;
        private float downX;
        private float downY;
        private boolean pulling;
        private float pullOffset;

        PullRefreshScrollView(android.content.Context context) {
            super(context);
            touchSlop = ViewConfiguration.get(context).getScaledTouchSlop();
        }

        @Override
        public boolean onInterceptTouchEvent(MotionEvent ev) {
            int action = ev.getActionMasked();
            if (action == MotionEvent.ACTION_DOWN) {
                userTouchedScroll = true;
                downX = ev.getX();
                downY = ev.getY();
                pulling = false;
                pullOffset = 0f;
            } else if (action == MotionEvent.ACTION_MOVE && !ptrRefreshing && isPullToRefreshEnabled() && getScrollY() <= 0) {
                float dx = ev.getX() - downX;
                float dy = ev.getY() - downY;
                if (dy > touchSlop && dy > Math.abs(dx) * 1.35f) {
                    pulling = true;
                    return true;
                }
            }
            return super.onInterceptTouchEvent(ev);
        }

        @Override
        public boolean onTouchEvent(MotionEvent ev) {
            if (!isPullToRefreshEnabled() || ptrRefreshing) {
                return super.onTouchEvent(ev);
            }
            int action = ev.getActionMasked();
            if (action == MotionEvent.ACTION_MOVE) {
                float dy = ev.getY() - downY;
                if (!pulling && getScrollY() <= 0 && dy > touchSlop && dy > Math.abs(ev.getX() - downX) * 1.35f) {
                    pulling = true;
                }
                if (pulling) {
                    if (dy <= 0f) {
                        pulling = false;
                        pullOffset = 0f;
                        resetPtrIndicator();
                        return super.onTouchEvent(ev);
                    }
                    float trigger = dp(64);
                    float maxPull = dp(104);
                    pullOffset = Math.min(maxPull, Math.max(0f, (dy - touchSlop) * 0.48f));
                    if (ptrIndicator != null) {
                        if (ptrIndicator.getVisibility() != View.VISIBLE) {
                            ptrIndicator.animate().cancel();
                            ptrIndicator.setVisibility(View.VISIBLE);
                        }
                        if (ptrSpinner != null) ptrSpinner.setVisibility(View.GONE);
                        if (ptrArrow != null) {
                            ptrArrow.setVisibility(View.VISIBLE);
                            ptrArrow.setRotation(pullOffset * 3.8f);
                            ptrArrow.setColorFilter(pullOffset >= trigger ? accentColor : textSecondary);
                        }
                        ptrIndicator.setTranslationY(-dp(44) + pullOffset);
                        ptrIndicator.setAlpha(Math.min(1f, pullOffset / dp(36)));
                    }
                    return true;
                }
            } else if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
                if (pulling) {
                    boolean triggered = action == MotionEvent.ACTION_UP && pullOffset >= dp(64);
                    pulling = false;
                    pullOffset = 0f;
                    if (triggered) {
                        startPullToRefresh();
                    } else {
                        resetPtrIndicator();
                    }
                    return true;
                }
            }
            return super.onTouchEvent(ev);
        }
    }

    private interface NavVectorPainter {
        void draw(Canvas canvas, Paint stroke);
    }

    private Drawable makeNavVector(final int color, final float strokeWidth, final NavVectorPainter painter) {
        return new Drawable() {
            private final Paint stroke = new Paint(Paint.ANTI_ALIAS_FLAG);

            {
                stroke.setColor(color);
                stroke.setStyle(Paint.Style.STROKE);
                stroke.setStrokeWidth(strokeWidth);
                stroke.setStrokeCap(Paint.Cap.ROUND);
                stroke.setStrokeJoin(Paint.Join.ROUND);
            }

            @Override
            public void draw(Canvas canvas) {
                float w = getBounds().width();
                float h = getBounds().height();
                if (w <= 0f || h <= 0f) return;
                float scale = Math.min(w, h) / 24f;
                float ox = getBounds().left + (w - 24f * scale) * 0.5f;
                float oy = getBounds().top + (h - 24f * scale) * 0.5f;
                canvas.save();
                canvas.translate(ox, oy);
                canvas.scale(scale, scale);
                painter.draw(canvas, stroke);
                canvas.restore();
            }

            @Override public void setAlpha(int alpha) { stroke.setAlpha(alpha); }
            @Override public void setColorFilter(ColorFilter cf) { stroke.setColorFilter(cf); }
            @Override @SuppressWarnings("deprecation") public int getOpacity() { return PixelFormat.TRANSLUCENT; }
        };
    }

    private Drawable makeNavHomeDrawable(int color, float strokeWidth) {
        return makeNavVector(color, strokeWidth, (canvas, stroke) -> {
            Path house = new Path();
            house.moveTo(3f, 10f);
            house.lineTo(12f, 3f);
            house.lineTo(21f, 10f);
            house.lineTo(21f, 20f);
            house.quadTo(21f, 21f, 20f, 21f);
            house.lineTo(4f, 21f);
            house.quadTo(3f, 21f, 3f, 20f);
            house.close();
            canvas.drawPath(house, stroke);
            Path door = new Path();
            door.moveTo(9f, 21f);
            door.lineTo(9f, 13f);
            door.lineTo(15f, 13f);
            door.lineTo(15f, 21f);
            canvas.drawPath(door, stroke);
        });
    }

    private Drawable makeNavSearchDrawable(int color, float strokeWidth) {
        return makeNavVector(color, strokeWidth, (canvas, stroke) -> {
            canvas.drawCircle(11f, 11f, 7.5f, stroke);
            canvas.drawLine(20.5f, 20.5f, 16.4f, 16.4f, stroke);
        });
    }

    private Drawable makeNavBookmarkDrawable(int color, float strokeWidth) {
        return makeNavVector(color, strokeWidth, (canvas, stroke) -> {
            Path p = new Path();
            p.moveTo(19f, 21f);
            p.lineTo(12f, 16f);
            p.lineTo(5f, 21f);
            p.lineTo(5f, 5f);
            p.quadTo(5f, 3f, 7f, 3f);
            p.lineTo(17f, 3f);
            p.quadTo(19f, 3f, 19f, 5f);
            p.close();
            canvas.drawPath(p, stroke);
        });
    }

    private Drawable makeNavSettingsDrawable(int color, float strokeWidth) {
        return makeNavVector(color, strokeWidth, (canvas, stroke) -> {
            canvas.drawCircle(12f, 12f, 3f, stroke);
            canvas.drawCircle(12f, 12f, 6.8f, stroke);
            for (int i = 0; i < 8; i++) {
                double a = i * Math.PI / 4.0;
                float x1 = 12f + (float) Math.cos(a) * 6.9f;
                float y1 = 12f + (float) Math.sin(a) * 6.9f;
                float x2 = 12f + (float) Math.cos(a) * 9.6f;
                float y2 = 12f + (float) Math.sin(a) * 9.6f;
                canvas.drawLine(x1, y1, x2, y2, stroke);
            }
        });
    }

    private Drawable makeNavRefreshDrawable(int color) {
        return makeNavVector(color, 2.2f, (canvas, stroke) -> {
            RectF arc = new RectF(4f, 4f, 20f, 20f);
            canvas.drawArc(arc, -40f, 290f, false, stroke);
            Path head = new Path();
            head.moveTo(20f, 4f);
            head.lineTo(20f, 10f);
            head.lineTo(14f, 10f);
            canvas.drawPath(head, stroke);
        });
    }

    private String screenKey() {
        if (activeDetails != null) {
            return "details|" + activeDetails.type + "|" + activeDetails.metaId;
        }
        String ac = activeAddonCollection != null ? activeAddonCollection.id : "";
        String rp = activeRowPage != null ? activeRowPage.ref.addon.manifestUrl + activeRowPage.ref.type + activeRowPage.ref.id : "";
        return activeTab + "|" + settingsPage + "|" + ac + "|" + rp;
    }

    /** Scrolls back once late-loading content is tall enough, unless the user takes over. */
    private void restoreScroll(String key, int y, int attempts) {
        if (mainScroll == null || userTouchedScroll || !key.equals(screenKey())) return;
        mainScroll.scrollTo(0, y);
        if (mainScroll.getScrollY() < y && attempts > 0) {
            main.postDelayed(() -> restoreScroll(key, y, attempts - 1), 50L);
        }
    }

    private void renderActiveTab() {
        heroTouched = false;
        PosterLoader.clearPending();
        String key = screenKey();
        if (renderedKey != null && mainScroll != null) scrollMemory.put(renderedKey, mainScroll.getScrollY());
        renderedKey = key;
        Integer saved = scrollMemory.get(key);
        userTouchedScroll = false;
        bodyContainer.removeAllViews();
        if (sourceButton != null) sourceButton.setVisibility(View.GONE); // Home turns it back on
        if (selectBar != null) selectBar.setVisibility(View.GONE); // the row editor turns it back on
        if (headerSubtitle != null) headerSubtitle.setVisibility(View.GONE);
        if (topBarAction != null) {
            topBarAction.setVisibility(View.GONE);
            topBarAction.setOnClickListener(null);
        }
        if (!"settings".equals(activeTab) || !"home".equals(settingsPage)) selectedRows = null;

        boolean isDetails = activeDetails != null;
        // Details and collection pages run edge to edge with their own back button
        boolean immersive = isDetails || activeAddonCollection != null || activeRowPage != null;
        setHomeFullBleed(false);
        // Tab roots have no "back": only pages opened from them do
        boolean subPage = "settings".equals(activeTab) && settingsPage != null;
        if (topBack != null) topBack.setVisibility(subPage ? View.VISIBLE : View.GONE);
        headerTitle.setTextSize(subPage ? 17f : 21f);
        headerTitle.setPadding(0, 0, 0, 0);
        if (!key.equals(shownKey)) {
            shownKey = key;
            setNavDockHidden(false);
            bodyContainer.animate().cancel();
            bodyContainer.setAlpha(0f);
            bodyContainer.setTranslationY(dp(12));
            bodyContainer.animate().alpha(1f).translationY(0f).setDuration(200).start();
        }
        if (topBar != null) topBar.setVisibility(immersive ? View.GONE : View.VISIBLE);
        if (topDivider != null) topDivider.setVisibility(immersive ? View.GONE : View.VISIBLE);
        bodyContainer.setPadding(
            immersive ? 0 : dp(12),
            immersive ? 0 : dp(10),
            immersive ? 0 : dp(12),
            isDetails ? 0 : navBodyBottomPadPx(false)
        );

        main.post(() -> {
            restoreScroll(key, isDetails ? 0 : (saved != null ? saved : 0), 20);
            PosterLoader.scheduleVisibilityCheck();
        });
        if (headerTitle != null) headerTitle.setTypeface(resolveTypeface(true, true));
        if (isDetails) {
            renderDetailsPage(activeDetails);
            applyTypographyToTree(bodyContainer);
            return;
        }
        if (activeAddonCollection != null) {
            headerTitle.setText(activeAddonCollection.title);
            renderAddonCollectionView(activeAddonCollection);
            applyTypographyToTree(bodyContainer);
            return;
        }
        if (activeRowPage != null) {
            renderRowPage(activeRowPage);
            applyTypographyToTree(bodyContainer);
            return;
        }
        switch (activeTab) {
            case "search":
                headerTitle.setText("Search");
                renderSearchTab();
                break;
            case "telegram":
                headerTitle.setText("Telegram");
                renderTelegramTab();
                break;
            case "library":
                headerTitle.setText("Library");
                renderLibraryTab();
                break;
            case "settings":
                headerTitle.setText(settingsHeaderTitle(settingsPage));
                renderSettingsTab();
                break;
            default:
                headerTitle.setText("TubeStream");
                renderHomeTab();
                break;
        }
        applyTypographyToTree(bodyContainer);
    }

    // ==================== HOME TAB ====================
    private void renderHomeTab() {
        if (addons.isEmpty() && !addonStore.getManifestUrls().isEmpty()) {
            showHomePlaceholders();
            return;
        }
        if (addons.isEmpty()) {
            LinearLayout heroEmpty = new LinearLayout(this);
            heroEmpty.setOrientation(LinearLayout.VERTICAL);
            GradientDrawable heroBg = new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                darkMode
                    ? new int[]{Color.parseColor("#241116"), surfaceColor}
                    : new int[]{Color.parseColor("#FFF1F3"), surfaceColor}
            );
            heroBg.setCornerRadius(dp(16));
            heroBg.setStroke(dp(1), dividerColor);
            heroEmpty.setBackground(heroBg);
            heroEmpty.setPadding(dp(18), dp(22), dp(18), dp(20));

            TextView eyebrow = label("TUBESTREAM", 11, true, accentColor);
            eyebrow.setIncludeFontPadding(false);
            eyebrow.setLetterSpacing(0.12f);
            heroEmpty.addView(eyebrow);

            TextView heading = label("Connect your first addon", 20, true, textPrimary);
            heading.setPadding(0, dp(6), 0, 0);
            heroEmpty.addView(heading);

            TextView msg = label(
                "Load Cinemeta for instant movie & series catalogs, or paste your own manifest.json link in Settings to browse and stream direct HTTP/debrid links.",
                13, false, textSecondary
            );
            msg.setLineSpacing(dp(2), 1f);
            msg.setPadding(0, dp(8), 0, dp(16));
            heroEmpty.addView(msg);

            LinearLayout btnRow = new LinearLayout(this);
            btnRow.setOrientation(LinearLayout.HORIZONTAL);
            btnRow.setGravity(Gravity.CENTER_VERTICAL);

            Button loadCinemeta = primaryRoundedButton("▶  Load Cinemeta");
            loadCinemeta.setOnClickListener(v -> {
                Toast.makeText(this, "Installing Cinemeta...", Toast.LENGTH_SHORT).show();
                addonStore.addManifestUrl("https://v3-cinemeta.strem.io/manifest.json");
                reloadAddonsAndRender();
            });
            LinearLayout.LayoutParams cinLp = new LinearLayout.LayoutParams(0, dp(40), 1.15f);
            cinLp.setMargins(0, 0, dp(8), 0);
            btnRow.addView(loadCinemeta, cinLp);

            Button goSettings = outlineButton("Open Settings");
            goSettings.setOnClickListener(v -> switchTab("settings"));
            btnRow.addView(goSettings, new LinearLayout.LayoutParams(0, dp(40), 1f));

            heroEmpty.addView(btnRow);
            bodyContainer.addView(heroEmpty);

            bodyContainer.addView(spacer(12));

            LinearLayout guideCard = settingsCard();
            TextView gTitle = label("Quick setup checklist", 13, true, textPrimary);
            gTitle.setPadding(0, 0, 0, dp(8));
            guideCard.addView(gTitle);

            boolean hasAddon = !addons.isEmpty();
            boolean hasGoogle = app.tubestream.extension.account.SecureTokenStore.isGoogleConnected(this);
            boolean hasTracker = app.tubestream.extension.tracking.TrackerSyncManager.hasAnyConnected();

            addOnboardingStep(guideCard, hasAddon, "1", "Add a source addon",
                hasAddon ? (addons.size() + " installed") : "Tap to install or paste a manifest.json URL",
                () -> { switchTab("settings"); openSettingsPage("addons"); });
            guideCard.addView(insetDivider(32));
            addOnboardingStep(guideCard, hasGoogle, "2", "Sign in for cloud backup",
                hasGoogle ? "Google Drive auto-restore ready" : "Optional — keeps your setup across reinstalls",
                () -> { switchTab("settings"); openSettingsPage("account"); });
            guideCard.addView(insetDivider(32));
            addOnboardingStep(guideCard, hasTracker, "3", "Connect Trakt or SIMKL",
                hasTracker ? app.tubestream.extension.tracking.TrackerSyncManager.connectedSummary() : "Optional — sync watch progress & ratings",
                () -> { switchTab("settings"); openSettingsPage("tracking"); });
            bodyContainer.addView(guideCard);
            return;
        }

        if (collectCatalogs("all").isEmpty() && getAllCollectionGroups().isEmpty()) {
            LinearLayout disabledCard = settingsCard();
            disabledCard.addView(label("No enabled catalog addons", 15, true, textPrimary));
            TextView msg = label("Enable or add a Stremio catalog addon in Settings to populate Home.", 12, false, textSecondary);
            msg.setPadding(0, dp(6), 0, dp(12));
            disabledCard.addView(msg);
            Button goSettings = primaryRoundedButton("Open Settings");
            goSettings.setOnClickListener(v -> switchTab("settings"));
            disabledCard.addView(goSettings, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(38)));
            bodyContainer.addView(disabledCard);
            return;
        }

        // Hero slot (populated when first catalog loads)
        heroSlot = new FrameLayout(this);
        LinearLayout.LayoutParams heroLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        heroLp.setMargins(-dp(12), 0, -dp(12), -dp(4));
        bodyContainer.addView(heroSlot, heroLp);

        // Offline / stale cache banner slot (below the hero, clear of the status bar)
        homeStaleBannerShown = false;
        homeBannerSlot = new LinearLayout(this);
        homeBannerSlot.setOrientation(LinearLayout.VERTICAL);
        bodyContainer.addView(homeBannerSlot);
        if (!heroItems.isEmpty()) renderHeroCard();

        renderCollectionImportHint();

        // Collections and catalogs in one user-ordered list, loaded in batches
        homePendingRows.clear();
        homeCatalogsSlot = new LinearLayout(this);
        homeCatalogsSlot.setOrientation(LinearLayout.VERTICAL);
        bodyContainer.addView(homeCatalogsSlot);
        homeLoadMoreBtn = null;

        List<HomeRow> rows = homeRows();
        boolean sourceShown = applyHomeSource(rows);
        HomeRow heroRow = null;
        for (HomeRow r : rows) {
            if (r.ref != null && !isCollectionType(r.ref.type)) { heroRow = r; break; }
        }
        homeHeroRowKey = heroRow != null ? heroRow.key : "";
        if (heroRow == null) {
            // Nothing left that could feed a hero, so don't keep an old one up
            heroItems.clear();
            heroSlot.removeAllViews();
            setHomeFullBleed(false);
        }
        if (rows.isEmpty()) {
            heroItems.clear();
            heroSlot.removeAllViews();
            setHomeFullBleed(false);
            if (!addons.isEmpty()) {
                bodyContainer.addView(label("No rows to show. Turn some on in Settings → Home.", 12, false, textSecondary));
            }
            return;
        }

        String chosenSource = libraryStore.getHomeSource();
        if (sourceShown && !chosenSource.isEmpty()
                && rows.size() == 1 && CONTINUE_ROW.equals(rows.get(0).key)
                && hasSourceNamed(chosenSource)) {
            bodyContainer.addView(label("All rows of " + sourceLabel.getText()
                + " are turned off in its catalog. Turn some on in Settings → Home.", 12, false, textSecondary));
        }

        // Room to scroll the last row clear of the floating button
        if (sourceShown) bodyContainer.addView(spacer(56));

        int initialCount = Math.min(rows.size(), HOME_INITIAL_CATALOGS);
        for (int i = 0; i < initialCount; i++) appendHomeRow(rows.get(i));
        if (rows.size() > initialCount) {
            homePendingRows.addAll(rows.subList(initialCount, rows.size()));
            renderHomeLoadMoreControl();
        }
    }

    private boolean shownOnHome(HomeRow r) {
        return !libraryStore.isCatalogHidden(r.key)
            && !libraryStore.isSwitchedOff(LibraryStore.ADDONS_OFF_HOME, r.addonTag);
    }

    private boolean shownInSource(HomeRow r) {
        return !libraryStore.isSwitchedOff(LibraryStore.ROWS_OFF_SOURCE, r.key)
            && !libraryStore.isSwitchedOff(LibraryStore.ADDONS_OFF_SOURCE, r.addonTag);
    }

    private boolean hasSourceNamed(String tag) {
        for (LoadedAddon addon : addons) {
            if (tag.equals(addonTag(addon.manifestUrl))) return true;
        }
        return false;
    }

    /**
     * Cuts the rows down to what Home should show now and shows the source button. Every addon and
     * extension that has a catalog is offered, even with all its rows off on Home; only its own-view
     * switch removes it. Continue watching follows the Home switch in every view.
     */
    private boolean applyHomeSource(List<HomeRow> rows) {
        Set<String> withRows = new HashSet<>();
        for (HomeRow r : rows) {
            if (!CONTINUE_ROW.equals(r.key)) withRows.add(r.addonTag);
        }
        List<String> tags = new ArrayList<>();
        List<String> names = new ArrayList<>();
        for (LoadedAddon addon : addons) {
            String tag = addonTag(addon.manifestUrl);
            if (withRows.contains(tag) && !tags.contains(tag)
                    && !libraryStore.isSwitchedOff(LibraryStore.ADDONS_OFF_SOURCE, tag)) {
                tags.add(tag);
                names.add(addon.name);
            }
        }

        // A source that is gone, disabled or unreachable falls back to everything
        final int chosen = sourceButton == null ? -1 : tags.indexOf(libraryStore.getHomeSource());
        if (chosen >= 0) {
            String tag = tags.get(chosen);
            rows.removeIf(r -> CONTINUE_ROW.equals(r.key)
                ? libraryStore.isCatalogHidden(r.key)
                : !tag.equals(r.addonTag) || !shownInSource(r));
        } else {
            rows.removeIf(r -> !shownOnHome(r));
        }
        if (tags.isEmpty() || sourceButton == null) return false;

        String current = chosen >= 0 ? names.get(chosen) : "All sources";
        sourceLabel.setText(current);
        sourceButton.setContentDescription("Choose what Home shows. Now: " + current);
        sourceButton.setOnClickListener(v -> showSourceChooser(tags, names, chosen));
        sourceButton.setVisibility(navSearchOpen ? View.GONE : View.VISIBLE);
        return true;
    }

    private void showSourceChooser(List<String> tags, List<String> names, int chosen) {
        String[] labels = new String[names.size() + 1];
        labels[0] = "All sources";
        for (int i = 0; i < names.size(); i++) labels[i + 1] = names.get(i);
        new AlertDialog.Builder(this)
            .setTitle("Show on Home")
            .setSingleChoiceItems(labels, chosen + 1, (dialog, which) -> {
                dialog.dismiss();
                if (which == chosen + 1) return;
                libraryStore.setHomeSource(which == 0 ? "" : tags.get(which - 1));
                heroItems.clear();
                heroIndex = 0;
                renderActiveTab();
                if (mainScroll != null) mainScroll.scrollTo(0, 0);
            })
            .setNegativeButton("Cancel", null)
            .show();
    }

    private void appendHomeRow(HomeRow row) {
        if (homeCatalogsSlot == null) return;
        final LinearLayout sectionSlot = new LinearLayout(this);
        sectionSlot.setOrientation(LinearLayout.VERTICAL);
        homeCatalogsSlot.addView(sectionSlot);
        // Titles arrive later for some rows, so hook whatever lands first in the slot
        sectionSlot.setOnHierarchyChangeListener(new ViewGroup.OnHierarchyChangeListener() {
            @Override
            public void onChildViewAdded(View parent, View child) {
                if (sectionSlot.indexOfChild(child) != 0) return;
                child.setOnLongClickListener(v -> {
                    showRowSheet(row);
                    return true;
                });
            }

            @Override
            public void onChildViewRemoved(View parent, View child) {}
        });
        if (CONTINUE_ROW.equals(row.key)) {
            continueSlot = sectionSlot;
            renderContinueWatching(sectionSlot, libraryStore.getContinueWatching());
        } else if (row.group != null) {
            sectionSlot.addView(homeSectionHeader(row.title));
            renderAddonCollectionFolderRow(sectionSlot, row.group.folders);
        } else if (isCollectionType(row.ref.type)) {
            loadCollectionCatalogShelf(sectionSlot, row.ref);
        } else {
            loadHomeCatalogShelf(sectionSlot, row.ref, row.key.equals(homeHeroRowKey));
        }
    }

    /** Every row that can appear on Home, in the user's order. Deleted rows are left out. */
    private List<HomeRow> homeRows() {
        Map<String, HomeRow> byKey = new java.util.LinkedHashMap<>();
        Set<String> collectionKeys = new java.util.HashSet<>();

        // Listed first and treated like a collection, so it starts at the top
        collectionKeys.add(CONTINUE_ROW);
        byKey.put(CONTINUE_ROW, new HomeRow(CONTINUE_ROW, "", "Continue watching", "Unfinished and next episodes", null, null));

        List<LibraryStore.AddonCollectionGroup> groups = getAllCollectionGroups();
        groups.sort((x, y) -> Boolean.compare(y.pinToTop, x.pinToTop));
        for (LibraryStore.AddonCollectionGroup g : groups) {
            if (g.folders.isEmpty()) continue;
            boolean imported = "imported".equals(g.source);
            String url = g.addonManifestUrl != null ? g.addonManifestUrl : "";
            String key = "g:" + Integer.toHexString((g.source + "|" + url + "|" + g.id).hashCode());
            String tag = addonTag(url);
            if (!imported && libraryStore.isRowRemoved(tag, key)) continue;
            collectionKeys.add(key);
            byKey.put(key, new HomeRow(key, tag, g.title,
                "Collection · " + g.folders.size() + (g.folders.size() == 1 ? " cover" : " covers"), null, g));
        }

        List<CatalogRef> catalogs = collectCatalogs("all");
        for (boolean collectionPass : new boolean[]{true, false}) {
            for (CatalogRef ref : catalogs) {
                boolean isCollection = isCollectionType(ref.type);
                // Catalogs the addon hides from Home only appear inside its collections
                if (isCollection != collectionPass || (!isCollection && !ref.showInHome)) continue;
                String key = catalogKey(ref);
                String tag = addonTag(ref.addon.manifestUrl);
                if (libraryStore.isRowRemoved(tag, key)) continue;
                if (isCollection) collectionKeys.add(key);
                byKey.put(key, new HomeRow(key, tag, ref.label,
                    isCollection ? "Collection · " + ref.addon.name : ref.addon.name, ref, null));
            }
        }

        List<HomeRow> out = new ArrayList<>();
        for (String key : HomeRowOrder.apply(libraryStore.getHomeOrder(),
                new ArrayList<>(byKey.keySet()), collectionKeys)) {
            out.add(byKey.get(key));
        }
        return out;
    }

    private static String addonTag(String manifestUrl) {
        return Integer.toHexString(manifestUrl.hashCode());
    }

    private void renderHomeLoadMoreControl() {
        if (homeLoadMoreBtn != null && homeLoadMoreBtn.getParent() instanceof ViewGroup vg) {
            vg.removeView(homeLoadMoreBtn);
            homeLoadMoreBtn = null;
        }
        if (homePendingRows.isEmpty() || homeCatalogsSlot == null) return;
        TextView more = label("Load more rows (" + homePendingRows.size() + " remaining)", 12, true, textPrimary);
        more.setGravity(Gravity.CENTER);
        more.setBackground(roundedBg(surfaceColor, 10, dividerColor, 1));
        more.setPadding(dp(12), dp(10), dp(12), dp(10));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(0, dp(12), 0, dp(6));
        more.setOnClickListener(v -> appendNextHomeCatalogBatch());
        homeLoadMoreBtn = more;
        homeCatalogsSlot.addView(more, lp);
    }

    private void maybeAppendMoreHomeCatalogs() {
        if (homeAppendingBatch || !"home".equals(activeTab) || activeAddonCollection != null || activeRowPage != null) return;
        if (homePendingRows.isEmpty() || mainScroll == null) return;
        View child = mainScroll.getChildAt(0);
        if (child == null) return;
        int distToBottom = child.getHeight() - (mainScroll.getScrollY() + mainScroll.getHeight());
        if (distToBottom < dp(500)) {
            appendNextHomeCatalogBatch();
        }
    }

    private void appendNextHomeCatalogBatch() {
        if (homeAppendingBatch || homePendingRows.isEmpty() || homeCatalogsSlot == null) return;
        homeAppendingBatch = true;
        try {
            if (homeLoadMoreBtn != null && homeLoadMoreBtn.getParent() instanceof ViewGroup vg) {
                vg.removeView(homeLoadMoreBtn);
                homeLoadMoreBtn = null;
            }
            int take = Math.min(HOME_BATCH_CATALOGS, homePendingRows.size());
            List<HomeRow> batch = new ArrayList<>(homePendingRows.subList(0, take));
            homePendingRows.subList(0, take).clear();
            for (HomeRow row : batch) appendHomeRow(row);
            renderHomeLoadMoreControl();
            PosterLoader.scheduleVisibilityCheck();
        } finally {
            homeAppendingBatch = false;
        }
    }

    private void loadHomeCatalogShelf(LinearLayout sectionSlot, CatalogRef ref, boolean seedHero) {
        sectionSlot.removeAllViews();
        JSONObject saved = client.peekCatalog(ref.addon.manifestUrl, ref.type, ref.id);
        JSONArray savedMetas = saved != null ? saved.optJSONArray("metas") : null;
        final String shown = savedMetas != null ? metasSignature(savedMetas) : null;
        if (savedMetas != null) {
            showHomeShelf(sectionSlot, ref, visibleMetas(savedMetas), seedHero);
        } else {
            sectionSlot.addView(homeSectionHeader(ref.label));
            int posterH = libraryStore.getCompactPosters() ? 158 : 182;
            sectionSlot.addView(skeleton(4, posterH * 2 / 3, posterH, true), new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(posterH)));
        }
        safeCatalogExec(() -> {
            StremioClient.Result<JSONObject> res = client.fetchCatalog(ref.addon.manifestUrl, ref.type, ref.id, null, null);
            JSONArray metas = res.data != null ? res.data.optJSONArray("metas") : null;
            if (res.error != null || metas == null) {
                if (shown != null) return;
                final String errMsg = res.error != null ? res.error : "Could not load catalog.";
                main.post(() -> showShelfError(sectionSlot, ref, seedHero, errMsg));
                return;
            }
            if (res.fromStaleCache) main.post(this::showStaleBanner);
            if (metasSignature(metas).equals(shown)) return;
            List<JSONObject> items = visibleMetas(metas);
            main.post(() -> showHomeShelf(sectionSlot, ref, items, seedHero));
        });
    }

    private List<JSONObject> visibleMetas(JSONArray metas) {
        List<JSONObject> out = new ArrayList<>();
        boolean hideWatched = libraryStore.getHideWatched();
        for (int i = 0; i < metas.length(); i++) {
            JSONObject m = metas.optJSONObject(i);
            if (m == null) continue;
            String id = m.optString("id", "");
            if (hideWatched && !id.isEmpty() && libraryStore.isWatched(id)) continue;
            out.add(m);
        }
        return out;
    }

    private void showHomeShelf(LinearLayout sectionSlot, CatalogRef ref, List<JSONObject> items, boolean seedHero) {
        // Checked by parent, not window: saved rows are drawn before the first frame
        if (isFinishing() || isDestroyed() || !"home".equals(activeTab)
                || sectionSlot.getParent() != homeCatalogsSlot) return;
        sectionSlot.removeAllViews();
        if (items.isEmpty()) return;
        if (seedHero && heroSlot != null && heroSlot.getParent() != null) {
            List<JSONObject> next = items.subList(0, Math.min(items.size(), 5));
            // Redrawing the same titles would only make the artwork blink
            if (heroSlot.getChildCount() == 0 || !metaIds(next).equals(metaIds(heroItems))) {
                heroItems.clear();
                heroItems.addAll(next);
                renderHeroCard();
            }
        }
        // Auto-promote catalogs whose returned metas are Nuvio/Xperience collection folders
        List<LibraryStore.AddonCollectionFolder> detectedFolders = new ArrayList<>();
        for (JSONObject item : items) {
            if (isCollectionMeta(item, ref.type)) {
                LibraryStore.AddonCollectionFolder f = LibraryStore.parseCollectionFolder(item, ref.addon.manifestUrl);
                if (f != null) detectedFolders.add(f);
            }
        }
        if (!detectedFolders.isEmpty() && detectedFolders.size() * 2 >= items.size()) {
            sectionSlot.addView(homeSectionHeader(ref.label));
            renderAddonCollectionFolderRow(sectionSlot, detectedFolders);
        } else {
            sectionSlot.addView(openableRowHeader(ref));
            renderShelfItems(sectionSlot, items, ref.type);
        }
    }

    private View openableRowHeader(CatalogRef ref) {
        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPadding(0, dp(6), 0, dp(4));
        TextView title = sectionHeader(ref.label);
        title.setPadding(dp(2), 0, dp(8), 0);
        header.addView(title, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView arrow = label("\u203A", 17, false, textSecondary);
        arrow.setGravity(Gravity.CENTER);
        arrow.setIncludeFontPadding(false);
        arrow.setPadding(dp(1), 0, 0, dp(2));
        arrow.setBackground(roundedBg(surfaceColor, 12, 0, 0));
        header.addView(arrow, new LinearLayout.LayoutParams(dp(24), dp(24)));
        header.setContentDescription("See all of " + ref.label);
        header.setOnClickListener(v -> {
            activeRowPage = new RowPage(ref);
            scrollMemory.remove("home|" + settingsPage + "||" + ref.addon.manifestUrl + ref.type + ref.id);
            renderActiveTab();
        });
        return header;
    }

    private void renderRowPage(RowPage page) {
        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(dp(14), dp(12), dp(14), 0);

        View back = HostUiBridge.createOverlayButton(
            this, HostUiBridge.ICON_BACK, "\u2190", "Back", false, textPrimary, v -> onBackPressed()
        );
        back.setBackground(roundedBg(surfaceColor, 20, 0, 0));
        content.addView(back, new LinearLayout.LayoutParams(dp(40), dp(40)));
        TextView title = label(page.ref.label, 26, true, textPrimary);
        title.setPadding(0, dp(14), 0, dp(2));
        content.addView(title);
        TextView from = label(page.ref.addon.name, 12, false, textSecondary);
        from.setPadding(0, 0, 0, dp(16));
        content.addView(from);

        rowPageGrid = new LinearLayout(this);
        rowPageGrid.setOrientation(LinearLayout.VERTICAL);
        content.addView(rowPageGrid);
        rowPageStatus = label("Loading...", 12, false, textSecondary);
        rowPageStatus.setGravity(Gravity.CENTER);
        rowPageStatus.setPadding(0, dp(10), 0, dp(10));
        content.addView(rowPageStatus);
        bodyContainer.addView(content);

        rowPageShown = 0;
        appendRowPageCards(page);
        if (page.items.isEmpty() && !page.done) loadRowPage(page);
    }

    /** Adds only full rows of three until the catalog ends, so later pages line up. */
    private void appendRowPageCards(RowPage page) {
        int end = page.done ? page.items.size() : page.items.size() - page.items.size() % 3;
        if (end > rowPageShown) {
            renderPosterGrid(rowPageGrid, page.items.subList(rowPageShown, end), page.ref.type, null);
            rowPageShown = end;
            PosterLoader.scheduleVisibilityCheck();
        }
        if (page.done) {
            rowPageStatus.setText("Nothing to show.");
            rowPageStatus.setVisibility(page.items.isEmpty() ? View.VISIBLE : View.GONE);
        }
    }

    private void maybeLoadMoreRowPage() {
        RowPage page = activeRowPage;
        if (page == null || activeDetails != null || page.loading || page.done || mainScroll == null) return;
        View child = mainScroll.getChildAt(0);
        if (child == null) return;
        if (child.getHeight() - (mainScroll.getScrollY() + mainScroll.getHeight()) < dp(600)) loadRowPage(page);
    }

    private void loadRowPage(RowPage page) {
        if (page.loading || page.done) return;
        page.loading = true;
        final int skip = page.received;
        safeCatalogExec(() -> {
            StremioClient.Result<JSONObject> res = skip == 0
                ? client.fetchCatalog(page.ref.addon.manifestUrl, page.ref.type, page.ref.id, null, null)
                : client.fetchCatalogPage(page.ref.addon.manifestUrl, page.ref.type, page.ref.id, skip);
            JSONArray metas = res.data != null ? res.data.optJSONArray("metas") : null;
            main.post(() -> {
                page.loading = false;
                if (isFinishing() || isDestroyed()) return;
                int added = 0;
                if (metas != null) {
                    page.received += metas.length();
                    for (JSONObject m : visibleMetas(metas)) {
                        String id = m.optString("id", "");
                        if (!id.isEmpty() && !page.seen.add(id)) continue;
                        page.items.add(m);
                        added++;
                    }
                }
                // Addons without paging repeat themselves or fail here, which ends the list
                page.done = added == 0 || page.items.size() >= 600;
                if (activeRowPage != page || activeDetails != null || !rowPageGrid.isAttachedToWindow()) return;
                appendRowPageCards(page);
                if (!page.done) rowPageGrid.post(this::maybeLoadMoreRowPage);
            });
        });
    }

    private void showShelfError(LinearLayout sectionSlot, CatalogRef ref, boolean seedHero, String errMsg) {
        if (isFinishing() || isDestroyed() || !"home".equals(activeTab) || !sectionSlot.isAttachedToWindow()) return;
        sectionSlot.removeAllViews();
        LinearLayout errRow = new LinearLayout(this);
        errRow.setOrientation(LinearLayout.HORIZONTAL);
        errRow.setGravity(Gravity.CENTER_VERTICAL);
        errRow.setBackground(roundedBg(surfaceColor, 10, dividerColor, 1));
        errRow.setPadding(dp(12), dp(8), dp(8), dp(8));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(0, dp(8), 0, 0);
        errRow.addView(label(ref.label + " · " + errMsg, 11, false, textSecondary),
            new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        Button retry = flatButton("Retry", accentColor);
        retry.setTextSize(11f);
        retry.setOnClickListener(v -> loadHomeCatalogShelf(sectionSlot, ref, seedHero));
        errRow.addView(retry);
        sectionSlot.addView(errRow, lp);
    }

    private void showStaleBanner() {
        if (isFinishing() || isDestroyed() || !"home".equals(activeTab)) return;
        if (homeStaleBannerShown || homeBannerSlot == null) return;
        homeStaleBannerShown = true;
        LinearLayout banner = new LinearLayout(this);
        banner.setOrientation(LinearLayout.HORIZONTAL);
        banner.setGravity(Gravity.CENTER_VERTICAL);
        banner.setBackground(roundedBg(surfaceColor, 10, accentColor, 1));
        banner.setPadding(dp(12), dp(7), dp(8), dp(7));
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        blp.setMargins(0, 0, 0, dp(8));
        banner.addView(label("Offline · Showing cached catalogs", 11, false, textPrimary),
            new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        Button refreshNow = flatButton("Refresh", accentColor);
        refreshNow.setTextSize(11f);
        refreshNow.setOnClickListener(v -> forceRefresh());
        banner.addView(refreshNow);
        homeBannerSlot.addView(banner, blp);
    }

    private int statusBarHeight() {
        WindowInsets wi = getWindow().getDecorView().getRootWindowInsets();
        if (wi != null && wi.getSystemWindowInsetTop() > 0) return wi.getSystemWindowInsetTop();
        int res = getResources().getIdentifier("status_bar_height", "dimen", "android");
        return res != 0 ? getResources().getDimensionPixelSize(res) : dp(24);
    }

    /** Home with a hero hides the title bar and lets the artwork run behind a clear status bar. */
    private void setHomeFullBleed(boolean on) {
        if (statusFade == null || homeBack == null) return;
        boolean was = homeFullBleed;
        homeFullBleed = on;
        View decor = getWindow().getDecorView();
        int layoutFlags = View.SYSTEM_UI_FLAG_LAYOUT_STABLE | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN;
        statusFade.setVisibility(on ? View.VISIBLE : View.GONE);
        if (on) {
            topBar.setVisibility(View.GONE);
            topDivider.setVisibility(View.GONE);
            bodyContainer.setPadding(dp(12), 0, dp(12), navBodyBottomPadPx(false));
            getWindow().setStatusBarColor(Color.TRANSPARENT);
            decor.setSystemUiVisibility(decor.getSystemUiVisibility() | layoutFlags);
        } else {
            homeBack.setVisibility(View.GONE);
            if (was) {
                decor.setSystemUiVisibility(decor.getSystemUiVisibility() & ~layoutFlags);
                HostUiBridge.syncSystemBars(this, bgColor, darkMode);
            }
        }
        int top = on ? statusBarHeight() : 0;
        FrameLayout.LayoutParams flp = (FrameLayout.LayoutParams) statusFade.getLayoutParams();
        flp.height = top;
        statusFade.setLayoutParams(flp);
        FrameLayout.LayoutParams blp = (FrameLayout.LayoutParams) homeBack.getLayoutParams();
        blp.setMargins(dp(10), top + dp(6), 0, 0);
        homeBack.setLayoutParams(blp);
        if (ptrIndicator != null) {
            FrameLayout.LayoutParams plp = (FrameLayout.LayoutParams) ptrIndicator.getLayoutParams();
            plp.topMargin = top;
            ptrIndicator.setLayoutParams(plp);
        }
        updateHomeChrome();
    }

    /** Fades the status bar back to solid and adds subtle parallax drift as the hero scrolls away. */
    private void updateHomeChrome() {
        if (!homeFullBleed || mainScroll == null || heroCardHeight <= 0) return;
        int sy = mainScroll.getScrollY();
        float p = Math.max(0f, Math.min(1f, sy / (heroCardHeight * 0.45f)));
        statusFade.setAlpha(p);
        homeBack.setAlpha(1f - p);
        homeBack.setVisibility(View.GONE); // Home is a tab root: nothing to go back to
        if (heroBackdropView != null) {
            float drift = Math.max(0f, Math.min(heroCardHeight * 0.35f, sy * 0.28f));
            heroBackdropView.setTranslationY(drift);
        }
        // Light icons over artwork; the theme's own icon color once the bar is solid
        View decor = getWindow().getDecorView();
        int flags = decor.getSystemUiVisibility();
        boolean darkIcons = p > 0.5f && !HostUiBridge.isColorDark(bgColor);
        int next = darkIcons ? flags | View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR
            : flags & ~View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR;
        if (next != flags) decor.setSystemUiVisibility(next);
    }

    private static final int[] HERO_AMBIENT_WASH = {
        Color.argb(148, 54, 75, 110),
        Color.argb(148, 110, 58, 66),
        Color.argb(148, 44, 89, 73),
        Color.argb(148, 99, 76, 45),
        Color.argb(148, 75, 62, 112)
    };

    private static final int[][] HERO_WORDMARK_PALETTES = {
        {Color.rgb(224, 195, 252), Color.rgb(245, 183, 200), Color.rgb(255, 216, 181)},
        {Color.rgb(186, 230, 253), Color.rgb(199, 210, 254), Color.rgb(245, 208, 254)},
        {Color.rgb(253, 230, 138), Color.rgb(252, 165, 165), Color.rgb(249, 168, 212)},
        {Color.rgb(167, 243, 208), Color.rgb(165, 243, 252), Color.rgb(191, 219, 254)},
        {Color.rgb(254, 215, 170), Color.rgb(253, 164, 175), Color.rgb(221, 214, 254)}
    };

    /** Container that intercepts horizontal hero swipes and drives card-by-card deck/peek motion without shifting the whole hero section. */
    private final class HeroSwipeFrameLayout extends FrameLayout {
        private float downX;
        private float downY;
        private float dragOriginPx;
        private boolean intercepting;
        private final int slop;

        HeroSwipeFrameLayout(Context ctx) {
            super(ctx);
            this.slop = ViewConfiguration.get(ctx).getScaledTouchSlop();
        }

        private boolean isCardCarouselActive() {
            return heroCarouselState != null && heroCarouselState.rootView == this && heroItems.size() > 1;
        }

        @Override
        public boolean onInterceptTouchEvent(MotionEvent ev) {
            switch (ev.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    downX = ev.getRawX();
                    downY = ev.getRawY();
                    intercepting = false;
                    heroTouched = true;
                    return false;
                case MotionEvent.ACTION_MOVE:
                    float dx = ev.getRawX() - downX;
                    float dy = ev.getRawY() - downY;
                    if (!intercepting && heroItems.size() > 1 && Math.abs(dx) > slop && Math.abs(dx) > Math.abs(dy)) {
                        intercepting = true;
                        cancelHeroCardAnimator();
                        dragOriginPx = heroCarouselState != null && heroCarouselState.rootView == this
                            ? heroCarouselState.dragPx : 0f;
                        if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(true);
                        return true;
                    }
                    return intercepting;
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    heroTouched = false;
                    restartHeroTimer();
                    intercepting = false;
                    return false;
                default:
                    return false;
            }
        }

        @Override
        public boolean onTouchEvent(MotionEvent ev) {
            float dx = ev.getRawX() - downX;
            switch (ev.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    downX = ev.getRawX();
                    downY = ev.getRawY();
                    cancelHeroCardAnimator();
                    dragOriginPx = isCardCarouselActive() ? heroCarouselState.dragPx : 0f;
                    heroTouched = true;
                    return true;
                case MotionEvent.ACTION_MOVE:
                    if (heroItems.size() > 1) {
                        if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(true);
                        if (isCardCarouselActive()) {
                            applyCarouselCardTransforms(heroCarouselState, dragOriginPx + dx);
                        }
                    }
                    return true;
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    heroTouched = false;
                    restartHeroTimer();
                    if (ev.getActionMasked() == MotionEvent.ACTION_UP && heroItems.size() > 1 && Math.abs(dx) > dp(42)) {
                        int dir = dx < 0 ? 1 : -1;
                        showHero(heroIndex + dir, dir);
                    } else if (isCardCarouselActive()) {
                        animateCarouselDragTo(heroCarouselState, heroCarouselState.dragPx, 0f, 220L);
                    }
                    intercepting = false;
                    return true;
                default:
                    return super.onTouchEvent(ev);
            }
        }
    }

    /** Lightweight Canvas countdown dot used by Portrait Rounded hero preset. */
    private final class HeroRingDotView extends View {
        private final boolean active;
        private final boolean running;
        private final long durationMs;
        private float progress;
        private final Paint dotPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint trackPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint arcPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF oval = new RectF();
        private android.animation.ValueAnimator animator;

        HeroRingDotView(Context ctx, boolean active, boolean running, long durationMs) {
            super(ctx);
            this.active = active;
            this.running = running;
            this.durationMs = durationMs;
            this.progress = running ? 0f : 1f;
            dotPaint.setStyle(Paint.Style.FILL);
            dotPaint.setColor(active ? Color.WHITE : Color.argb(88, 255, 255, 255));
            trackPaint.setStyle(Paint.Style.STROKE);
            trackPaint.setStrokeWidth(1.5f * density);
            trackPaint.setColor(Color.argb(56, 255, 255, 255));
            arcPaint.setStyle(Paint.Style.STROKE);
            arcPaint.setStrokeWidth(1.7f * density);
            arcPaint.setStrokeCap(Paint.Cap.ROUND);
            arcPaint.setColor(Color.WHITE);
        }

        @Override
        protected void onAttachedToWindow() {
            super.onAttachedToWindow();
            if (active && running) {
                if (animator != null) animator.cancel();
                animator = android.animation.ValueAnimator.ofFloat(0f, 1f);
                animator.setDuration(durationMs);
                animator.setInterpolator(new android.view.animation.LinearInterpolator());
                animator.addUpdateListener(a -> {
                    progress = (float) a.getAnimatedValue();
                    invalidate();
                });
                animator.start();
            }
        }

        @Override
        protected void onDetachedFromWindow() {
            if (animator != null) {
                animator.cancel();
                animator = null;
            }
            super.onDetachedFromWindow();
        }

        @Override
        protected void onDraw(Canvas canvas) {
            float cx = getWidth() * 0.5f;
            float cy = getHeight() * 0.5f;
            canvas.drawCircle(cx, cy, (active ? 2.4f : 2.1f) * density, dotPaint);
            if (active) {
                float r = 6.2f * density;
                oval.set(cx - r, cy - r, cx + r, cy + r);
                canvas.drawOval(oval, trackPaint);
                canvas.drawArc(oval, -90f, 360f * Math.max(0f, Math.min(1f, progress)), false, arcPaint);
            }
        }
    }

    private int computeHeroViewportHeightPx(
        String heroStyle, boolean showWatch, boolean showSave, boolean showInfo,
        boolean showDescription, boolean showDots
    ) {
        int screenH = getResources().getDisplayMetrics().heightPixels;
        boolean portraitOverlay = "portrait-fade".equals(heroStyle) || "portrait-rounded".equals(heroStyle);
        float ratio = portraitOverlay ? 0.55f : 0.60f;
        int floorDp = portraitOverlay ? 360 : 390;
        int maxH = Math.max(dp(floorDp), Math.round(screenH * ratio));
        boolean hasActions = showWatch || showSave || showInfo;
        int shrinkDp = 0;
        if (!hasActions) shrinkDp += 34;
        if (portraitOverlay) {
            if (!showDescription && !showDots) shrinkDp += 34;
            else if (!showDescription) shrinkDp += 14;
            else if (!showDots) shrinkDp += 8;
        } else {
            if (!showDescription) shrinkDp += 18;
            if (!showDots) shrinkDp += 18;
        }
        int minH = Math.max(dp(300), maxH - dp(portraitOverlay ? 72 : 70));
        return Math.max(minH, Math.min(maxH, maxH - dp(shrinkDp)));
    }

    private TextView buildHeroFrostedPill(String text, boolean isRating) {
        TextView pill = new TextView(this);
        if (isRating) {
            android.text.SpannableStringBuilder sb = new android.text.SpannableStringBuilder("★ ");
            sb.setSpan(new android.text.style.ForegroundColorSpan(Color.rgb(251, 191, 36)),
                0, 1, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            sb.append(text);
            pill.setText(sb);
        } else {
            pill.setText(text);
        }
        pill.setTextSize(10.5f);
        pill.setTypeface(null, Typeface.BOLD);
        pill.setTextColor(Color.argb(235, 255, 255, 255));
        pill.setFontFeatureSettings("tnum");
        pill.setSingleLine(true);
        pill.setIncludeFontPadding(false);
        pill.setGravity(Gravity.CENTER);
        pill.setPadding(dp(9), dp(4), dp(9), dp(4));
        pill.setBackground(roundedBg(Color.argb(32, 255, 255, 255), 999, Color.argb(36, 255, 255, 255), 1));
        return pill;
    }

    private LinearLayout buildHeroActionRow(
        JSONObject item, String id, String type, String title, String poster,
        String year, String rating, boolean showWatch, boolean showSave, boolean showInfo,
        boolean centered
    ) {
        LinearLayout actions = new LinearLayout(this);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        actions.setGravity(centered ? Gravity.CENTER : (Gravity.START | Gravity.CENTER_VERTICAL));

        if (showWatch) {
            Button watchBtn = new Button(this);
            watchBtn.setText("▶  Watch");
            watchBtn.setAllCaps(false);
            watchBtn.setTextSize(12f);
            watchBtn.setTypeface(null, Typeface.BOLD);
            watchBtn.setTextColor(Color.rgb(12, 12, 16));
            watchBtn.setIncludeFontPadding(false);
            watchBtn.setGravity(Gravity.CENTER);
            watchBtn.setMinHeight(0);
            watchBtn.setMinimumHeight(0);
            watchBtn.setMinWidth(0);
            watchBtn.setMinimumWidth(0);
            watchBtn.setPadding(dp(16), 0, dp(18), 0);
            watchBtn.setBackground(roundedBg(Color.WHITE, 999, 0, 0));
            watchBtn.setElevation(dp(4));
            watchBtn.setOnClickListener(v -> openCardTarget(id, type, title, poster, item, false, null, null));
            actions.addView(watchBtn, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(34)));
        }

        if (showSave) {
            boolean saved = libraryStore.isSaved(id, type);
            Button saveBtn = new Button(this);
            saveBtn.setText(saved ? "✓  Saved" : "+  Save");
            saveBtn.setAllCaps(false);
            saveBtn.setTextSize(12f);
            saveBtn.setTypeface(null, Typeface.BOLD);
            saveBtn.setTextColor(saved ? Color.rgb(12, 12, 16) : Color.WHITE);
            saveBtn.setIncludeFontPadding(false);
            saveBtn.setGravity(Gravity.CENTER);
            saveBtn.setMinHeight(0);
            saveBtn.setMinimumHeight(0);
            saveBtn.setMinWidth(0);
            saveBtn.setMinimumWidth(0);
            saveBtn.setPadding(dp(14), 0, dp(14), 0);
            saveBtn.setBackground(roundedBg(
                saved ? Color.argb(242, 255, 255, 255) : Color.argb(44, 255, 255, 255),
                999,
                saved ? Color.WHITE : Color.argb(66, 255, 255, 255),
                1
            ));
            saveBtn.setOnClickListener(v -> {
                LibraryStore.SavedItem si = new LibraryStore.SavedItem();
                si.id = id; si.type = type; si.name = title; si.poster = poster; si.year = year;
                si.rating = rating.isEmpty() ? "" : "IMDb " + rating;
                libraryStore.toggleSaved(si);
                if (heroCarouselState != null
                        && heroCarouselState.matches(libraryStore.getHeroStyle(), heroItems, currentHeroVisibilityKey(), heroSlot)) {
                    refreshHeroCarouselInfo(heroCarouselState);
                } else {
                    renderHeroCard();
                }
            });
            LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(34));
            if (showWatch) slp.setMargins(dp(8), 0, 0, 0);
            actions.addView(saveBtn, slp);
        }

        if (showInfo) {
            ImageView infoBtn = new ImageView(this);
            infoBtn.setScaleType(ImageView.ScaleType.CENTER);
            infoBtn.setImageDrawable(UiIcons.get("info", Color.WHITE));
            infoBtn.setBackground(roundedBg(Color.argb(42, 255, 255, 255), 999, Color.argb(66, 255, 255, 255), 1));
            infoBtn.setContentDescription("More details for " + title);
            infoBtn.setOnClickListener(v -> openDetailsDialog(id, type, title, poster, item));
            LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(dp(34), dp(34));
            if (showWatch || showSave) ilp.setMargins(dp(8), 0, 0, 0);
            actions.addView(infoBtn, ilp);
        }

        return actions;
    }

    private LinearLayout buildHeroDotsRow(int count, int activeIdx, String dotMode) {
        LinearLayout dots = new LinearLayout(this);
        dots.setOrientation(LinearLayout.HORIZONTAL);
        dots.setGravity(Gravity.CENTER);
        boolean autoRotate = libraryStore.getAutoRotateHero();
        for (int i = 0; i < count; i++) {
            final int idx = i;
            boolean active = i == activeIdx;
            if ("ring".equals(dotMode)) {
                HeroRingDotView ringDot = new HeroRingDotView(this, active, autoRotate, HERO_INTERVAL_MS);
                ringDot.setContentDescription("Show slide " + (i + 1));
                ringDot.setOnClickListener(v -> {
                    showHero(idx, idx > heroIndex ? 1 : -1);
                    restartHeroTimer();
                });
                LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(dp(17), dp(17));
                if (i < count - 1) rlp.setMargins(0, 0, dp(3), 0);
                dots.addView(ringDot, rlp);
            } else {
                View dot = new View(this);
                int activeW = "dash".equals(dotMode) ? dp(18) : dp(16);
                int inactiveW = "dash".equals(dotMode) ? dp(10) : dp(5);
                int hDp = "dash".equals(dotMode) ? 3 : 5;
                dot.setBackground(roundedBg(active ? Color.WHITE : Color.argb(88, 255, 255, 255), 999, 0, 0));
                LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(active ? activeW : inactiveW, dp(hDp));
                if (i < count - 1) dlp.setMargins(0, 0, dp(5), 0);
                dot.setContentDescription("Show slide " + (i + 1));
                dot.setOnClickListener(v -> {
                    showHero(idx, idx > heroIndex ? 1 : -1);
                    restartHeroTimer();
                });
                dots.addView(dot, dlp);
            }
        }
        return dots;
    }

    private TextView buildHeroWordmark(String title, int textSp, int paletteIdx, boolean centered) {
        TextView tv = label(title.toUpperCase(Locale.US), textSp, false, Color.WHITE);
        tv.setTag("title_font");
        if ("embedded".equals(libraryStore.getFontStyle()) && resolveEmbeddedBaseTypeface() != null) {
            tv.setTypeface(resolveTypeface(false, true));
        } else {
            tv.setTypeface(Typeface.create("sans-serif-light", Typeface.NORMAL));
        }
        tv.setLetterSpacing(centered ? 0.12f : 0.06f);
        tv.setSingleLine(true);
        tv.setEllipsize(TextUtils.TruncateAt.END);
        if (centered) tv.setGravity(Gravity.CENTER);
        tv.setShadowLayer(12f, 0f, 3f, Color.argb(145, 0, 0, 0));
        final int[] pal = HERO_WORDMARK_PALETTES[Math.floorMod(paletteIdx, HERO_WORDMARK_PALETTES.length)];
        tv.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
            int w = r - l;
            if (w > 0) {
                tv.getPaint().setShader(new LinearGradient(
                    0f, 0f, (float) w, 0f, pal, null, Shader.TileMode.CLAMP
                ));
                tv.invalidate();
            }
        });
        return tv;
    }

    private String currentHeroVisibilityKey() {
        return libraryStore.getHeroShowWatch() + "|" + libraryStore.getHeroShowSave() + "|"
            + libraryStore.getHeroShowInfo() + "|" + libraryStore.getHeroShowDescription() + "|"
            + libraryStore.getHeroShowDots();
    }

    private final class HeroCarouselState {
        final String style;
        final String signature;
        final String visibilityKey;
        final int count;
        final float cardW;
        final boolean darkBg;
        final FrameLayout rootView;
        final FrameLayout stage;
        final FrameLayout infoHost;
        final View ambientWashView;
        final ImageView glowImg;
        final List<FrameLayout> cards = new ArrayList<>();
        final List<TextView> cardKickers = new ArrayList<>();
        int activeIdx;
        float dragPx;
        int lastFrontIdx = -1;

        HeroCarouselState(
            String style, String signature, String visibilityKey, int count, float cardW, boolean darkBg,
            FrameLayout rootView, FrameLayout stage, FrameLayout infoHost, View ambientWashView, ImageView glowImg,
            int activeIdx
        ) {
            this.style = style;
            this.signature = signature;
            this.visibilityKey = visibilityKey;
            this.count = count;
            this.cardW = cardW;
            this.darkBg = darkBg;
            this.rootView = rootView;
            this.stage = stage;
            this.infoHost = infoHost;
            this.ambientWashView = ambientWashView;
            this.glowImg = glowImg;
            this.activeIdx = activeIdx;
        }

        boolean matches(String curStyle, List<JSONObject> items, String curVisKey, FrameLayout slot) {
            return slot != null
                && rootView.getParent() == slot
                && style.equals(curStyle)
                && ("centered-peek".equals(style) || "fanned-deck".equals(style))
                && count == items.size()
                && count > 0
                && visibilityKey.equals(curVisKey)
                && signature.equals(metaIds(items));
        }
    }

    private void applyCarouselCardTransforms(HeroCarouselState state, float dragPx) {
        if (state == null || state.cards.isEmpty() || state.cardW <= 0f) return;
        state.dragPx = dragPx;
        int count = state.cards.size();
        boolean isDeck = "fanned-deck".equals(state.style);
        float dragRatio = dragPx / state.cardW;

        final float[] absOffsets = new float[count];
        Integer[] order = new Integer[count];
        int closestIdx = state.activeIdx;
        float closestAbs = Float.MAX_VALUE;

        for (int i = 0; i < count; i++) {
            order[i] = i;
            int base = circularHeroOffset(i, state.activeIdx, count);
            float offset = base + dragRatio;
            float abs = Math.abs(offset);
            absOffsets[i] = abs;
            if (abs < closestAbs) {
                closestAbs = abs;
                closestIdx = i;
            }

            FrameLayout card = state.cards.get(i);
            if (isDeck) {
                card.setTranslationX(offset * state.cardW * 0.46f);
                card.setTranslationY(Math.min(abs * dp(7), dp(16)));
                float sc = Math.max(0.68f, 1f - abs * 0.14f);
                card.setScaleX(sc);
                card.setScaleY(sc);
                card.setRotation(Math.max(-15f, Math.min(15f, offset * 7f)));
                card.setRotationY(Math.max(-20f, Math.min(20f, offset * -7f)));
                card.setAlpha(abs > 2.4f ? 0f : Math.max(0.32f, 1f - abs * 0.26f));
                card.setElevation(dp(Math.max(1, Math.round(12f - abs * 4f))));
            } else {
                card.setTranslationX(offset * (state.cardW + dp(12)));
                card.setTranslationY(0f);
                float sc = Math.max(0.80f, 1f - abs * 0.14f);
                card.setScaleX(sc);
                card.setScaleY(sc);
                card.setRotation(0f);
                card.setRotationY(0f);
                card.setAlpha(abs > 1.8f ? 0f : Math.max(0.55f, 1f - abs * 0.34f));
                card.setElevation(dp(Math.max(1, Math.round(10f - abs * 4f))));
                if (i < state.cardKickers.size()) {
                    TextView kicker = state.cardKickers.get(i);
                    kicker.setAlpha(Math.max(0f, Math.min(1f, 1f - abs * 2.2f)));
                }
            }
        }

        if (closestIdx != state.lastFrontIdx) {
            state.lastFrontIdx = closestIdx;
            java.util.Arrays.sort(order, (a, b) -> Float.compare(absOffsets[b], absOffsets[a]));
            for (int idx : order) {
                state.cards.get(idx).bringToFront();
            }
        }
    }

    private void animateCarouselDragTo(HeroCarouselState state, float fromPx, float toPx, long durationMs) {
        cancelHeroCardAnimator();
        if (state == null) return;
        applyCarouselCardTransforms(state, fromPx);
        heroCardAnimator = android.animation.ValueAnimator.ofFloat(fromPx, toPx);
        heroCardAnimator.setDuration(durationMs);
        heroCardAnimator.setInterpolator(new PathInterpolator(0.22f, 1f, 0.36f, 1f));
        heroCardAnimator.addUpdateListener(anim -> {
            if (heroCarouselState != state) {
                anim.cancel();
                return;
            }
            applyCarouselCardTransforms(state, (float) anim.getAnimatedValue());
        });
        heroCardAnimator.start();
    }

    private void refreshHeroCarouselInfo(HeroCarouselState state) {
        if (state == null || state.infoHost == null || heroItems.isEmpty()) return;
        int safeIdx = Math.floorMod(state.activeIdx, heroItems.size());
        LinearLayout nextInfo = buildCarouselHeroInfo(state.style, safeIdx, heroItems.size(), state.darkBg);
        state.infoHost.removeAllViews();
        state.infoHost.addView(nextInfo, new FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ));
        nextInfo.setAlpha(0.68f);
        nextInfo.animate().alpha(1f).setDuration(220).start();
    }

    private void transitionHeroCarouselInPlace(int nextIdx, int direction) {
        HeroCarouselState state = heroCarouselState;
        if (state == null || heroItems.isEmpty()) return;
        cancelHeroCardAnimator();

        int prevIdx = state.activeIdx;
        int step = (state.count == 2 && (direction == 1 || direction == -1))
            ? direction
            : circularHeroOffset(nextIdx, prevIdx, state.count);
        if (step == 0 && Math.abs(state.dragPx) < 1f) return;

        float startDragPx = state.dragPx + step * state.cardW;
        state.activeIdx = nextIdx;
        heroIndex = nextIdx;

        // Crossfade only ambient wash / blurred glow and info text — hero container itself stays stationary
        if ("centered-peek".equals(state.style) && state.ambientWashView != null) {
            int washColor = HERO_AMBIENT_WASH[Math.floorMod(nextIdx, HERO_AMBIENT_WASH.length)];
            GradientDrawable washBg = new GradientDrawable();
            washBg.setGradientType(GradientDrawable.RADIAL_GRADIENT);
            washBg.setGradientCenter(0.5f, 0.34f);
            washBg.setGradientRadius(dp(240));
            washBg.setColors(new int[]{washColor, Color.argb(0, Color.red(washColor), Color.green(washColor), Color.blue(washColor))});
            state.ambientWashView.setBackground(washBg);
        } else if ("fanned-deck".equals(state.style) && state.glowImg != null) {
            JSONObject nextItem = heroItems.get(nextIdx);
            String p = nextItem.optString("poster", "");
            String bg = nextItem.optString("background", p);
            String art = !p.isEmpty() ? p : bg;
            if (!art.isEmpty()) PosterLoader.load(state.glowImg, art, 360);
        }

        refreshHeroCarouselInfo(state);
        animateCarouselDragTo(state, startDragPx, 0f, 420L);
        restartHeroTimer();
    }

    private LinearLayout buildCarouselHeroInfo(String heroStyle, int safeIdx, int safeCount, boolean darkBg) {
        JSONObject item = heroItems.get(safeIdx);
        boolean isDeck = "fanned-deck".equals(heroStyle);
        boolean showWatch = libraryStore.getHeroShowWatch();
        boolean showSave = libraryStore.getHeroShowSave();
        boolean showInfo = libraryStore.getHeroShowInfo();
        boolean showDescription = libraryStore.getHeroShowDescription();
        boolean showDots = libraryStore.getHeroShowDots();
        boolean hasActions = showWatch || showSave || showInfo;

        String id = item.optString("id", "");
        String type = item.optString("type", "movie");
        String title = item.optString("name", "Featured");
        String poster = item.optString("poster", "");
        String logoUrl = item.optString("logo", "");
        String year = item.optString("releaseInfo", "");
        if (year.length() > 4) year = year.substring(0, 4);
        String rating = item.optString("imdbRating", "");
        String description = item.optString("description", "").trim();
        String duration = item.optString("runtime", "series".equals(type) ? "Series" : "2h 08m").trim();
        if (duration.isEmpty()) duration = "series".equals(type) ? "Series" : "2h 08m";
        String typeLabel = "series".equals(type) ? "Series" : "Movie";
        String primaryGenre = typeLabel;
        org.json.JSONArray genresArr = item.optJSONArray("genres");
        if (genresArr != null && genresArr.length() > 0) {
            String gn = genresArr.optString(0, "").trim();
            if (!gn.isEmpty()) primaryGenre = gn;
        }

        LinearLayout infoCol = new LinearLayout(this);
        infoCol.setOrientation(LinearLayout.VERTICAL);
        infoCol.setGravity(Gravity.CENTER_HORIZONTAL);
        infoCol.setPadding(dp(20), 0, dp(20), 0);

        if (!logoUrl.isEmpty()) {
            ImageView logoView = new ImageView(this);
            logoView.setScaleType(ImageView.ScaleType.FIT_CENTER);
            logoView.setAdjustViewBounds(true);
            LinearLayout.LayoutParams llp = new LinearLayout.LayoutParams(dp(236), dp(42));
            llp.bottomMargin = dp(2);
            infoCol.addView(logoView, llp);
            PosterLoader.load(logoView, logoUrl, dp(420));
        } else {
            TextView tView = label(title.toUpperCase(Locale.US), 23, false, Color.WHITE);
            tView.setTag("title_font");
            if ("embedded".equals(libraryStore.getFontStyle()) && resolveEmbeddedBaseTypeface() != null) {
                tView.setTypeface(resolveTypeface(false, true));
            } else {
                tView.setTypeface(Typeface.create("sans-serif-light", Typeface.NORMAL));
            }
            tView.setLetterSpacing(0.14f);
            tView.setGravity(Gravity.CENTER);
            tView.setSingleLine(true);
            tView.setEllipsize(TextUtils.TruncateAt.END);
            tView.setShadowLayer(12f, 0f, 3f, Color.argb(145, 0, 0, 0));
            LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            tlp.bottomMargin = dp(2);
            infoCol.addView(tView, tlp);
        }

        android.text.SpannableStringBuilder metaSb = new android.text.SpannableStringBuilder();
        if (!year.isEmpty()) metaSb.append(year);
        if (!rating.isEmpty()) {
            if (metaSb.length() > 0) metaSb.append("  ·  ");
            int sStart = metaSb.length();
            metaSb.append("★ ").append(rating);
            metaSb.setSpan(new android.text.style.ForegroundColorSpan(Color.rgb(251, 191, 36)),
                sStart, sStart + 1, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
        if (!primaryGenre.isEmpty()) {
            if (metaSb.length() > 0) metaSb.append("  ·  ");
            metaSb.append(primaryGenre);
        }
        if (isDeck && !duration.isEmpty()) {
            if (metaSb.length() > 0) metaSb.append("  ·  ");
            metaSb.append(duration);
        }
        TextView mView = new TextView(this);
        mView.setText(metaSb);
        mView.setTextSize(11f);
        mView.setTextColor(Color.argb(215, 226, 232, 240));
        mView.setFontFeatureSettings("tnum");
        mView.setSingleLine(true);
        mView.setGravity(Gravity.CENTER);
        mView.setPadding(0, dp(1), 0, dp(3));
        infoCol.addView(mView);

        if (showDescription && !description.isEmpty()) {
            TextView dView = label(description, 11, false, Color.argb(190, 226, 232, 240));
            dView.setMaxLines(1);
            dView.setEllipsize(TextUtils.TruncateAt.END);
            dView.setGravity(Gravity.CENTER);
            dView.setPadding(0, 0, 0, dp(5));
            infoCol.addView(dView);
        }

        if (hasActions) {
            LinearLayout actions = buildHeroActionRow(item, id, type, title, poster, year, rating, showWatch, showSave, showInfo, true);
            LinearLayout.LayoutParams alp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            alp.bottomMargin = dp(showDots && safeCount > 1 ? 6 : 0);
            infoCol.addView(actions, alp);
        }

        if (showDots && safeCount > 1) {
            infoCol.addView(buildHeroDotsRow(safeCount, safeIdx, isDeck ? "pill" : "dash"));
        }

        return infoCol;
    }

    private void renderHeroCard() {
        if (heroSlot == null || heroItems.isEmpty()) return;
        cancelHeroCardAnimator();
        heroCarouselState = null;
        heroSlot.removeAllViews();

        int safeCount = heroItems.size();
        int safeIdx = Math.floorMod(heroIndex, safeCount);
        JSONObject item = heroItems.get(safeIdx);
        String heroStyle = libraryStore.getHeroStyle();
        boolean showWatch = libraryStore.getHeroShowWatch();
        boolean showSave = libraryStore.getHeroShowSave();
        boolean showInfo = libraryStore.getHeroShowInfo();
        boolean showDescription = libraryStore.getHeroShowDescription();
        boolean showDots = libraryStore.getHeroShowDots();
        boolean hasActions = showWatch || showSave || showInfo;

        String id = item.optString("id", "");
        String type = item.optString("type", "movie");
        String title = item.optString("name", "Featured");
        String poster = item.optString("poster", "");
        String bgUrl = item.optString("background", poster);
        String logoUrl = item.optString("logo", "");
        String year = item.optString("releaseInfo", "");
        if (year.length() > 4) year = year.substring(0, 4);
        String rating = item.optString("imdbRating", "");
        String description = item.optString("description", "").trim();
        String duration = item.optString("runtime", "series".equals(type) ? "Series" : "2h 08m").trim();
        if (duration.isEmpty()) duration = "series".equals(type) ? "Series" : "2h 08m";
        String typeLabel = "series".equals(type) ? "Series" : "Movie";
        String kicker = safeIdx == 0
            ? ("series".equals(type) ? "New Season" : "Featured")
            : ("Featured · " + typeLabel);

        List<String> genres = new ArrayList<>();
        org.json.JSONArray genresArr = item.optJSONArray("genres");
        if (genresArr != null) {
            for (int g = 0; g < Math.min(genresArr.length(), 2); g++) {
                String gn = genresArr.optString(g, "").trim();
                if (!gn.isEmpty()) genres.add(gn);
            }
        }
        String primaryGenre = !genres.isEmpty() ? genres.get(0) : typeLabel;

        int cardH = computeHeroViewportHeightPx(heroStyle, showWatch, showSave, showInfo, showDescription, showDots);
        heroCardHeight = cardH;
        heroBackdropView = null;

        ViewGroup.LayoutParams slotLp = heroSlot.getLayoutParams();
        if (slotLp instanceof LinearLayout.LayoutParams) {
            LinearLayout.LayoutParams hl = (LinearLayout.LayoutParams) slotLp;
            int targetBottom = "portrait-fade".equals(heroStyle) ? -dp(16)
                : ("portrait-rounded".equals(heroStyle) ? dp(8) : -dp(4));
            if (hl.bottomMargin != targetBottom) {
                hl.bottomMargin = targetBottom;
                heroSlot.setLayoutParams(hl);
            }
        }

        HeroSwipeFrameLayout root = new HeroSwipeFrameLayout(this);
        root.setClipChildren(true);
        root.setClipToPadding(true);
        int screenW = getResources().getDisplayMetrics().widthPixels;
        int topSafe = statusBarHeight();

        boolean darkBg = HostUiBridge.isColorDark(bgColor);

        if ("centered-peek".equals(heroStyle)) {
            root.setBackgroundColor(Color.rgb(17, 20, 23));

            View radialWash = new View(this);
            int washColor = HERO_AMBIENT_WASH[Math.floorMod(safeIdx, HERO_AMBIENT_WASH.length)];
            GradientDrawable washBg = new GradientDrawable();
            washBg.setGradientType(GradientDrawable.RADIAL_GRADIENT);
            washBg.setGradientCenter(0.5f, 0.34f);
            washBg.setGradientRadius(dp(240));
            washBg.setColors(new int[]{washColor, Color.argb(0, Color.red(washColor), Color.green(washColor), Color.blue(washColor))});
            radialWash.setBackground(washBg);
            root.addView(radialWash, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, cardH));

            int midBg = Color.argb(darkBg ? 140 : 96, Color.red(bgColor), Color.green(bgColor), Color.blue(bgColor));
            View bottomBlend = new View(this);
            bottomBlend.setBackground(new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{bgColor & 0x00FFFFFF, midBg, bgColor}
            ));
            root.addView(bottomBlend, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(darkBg ? 46 : 22), Gravity.BOTTOM
            ));

            LinearLayout col = new LinearLayout(this);
            col.setOrientation(LinearLayout.VERTICAL);
            col.setGravity(Gravity.BOTTOM);
            col.setClipChildren(false);
            col.setClipToPadding(false);
            col.setPadding(0, topSafe + dp(6), 0, dp(darkBg ? 8 : 14));

            int stageH = Math.max(dp(208), Math.round(cardH * 0.54f));
            int cardW = Math.min(screenW - dp(76), dp(300));
            int peekCardH = stageH - dp(10);

            FrameLayout stage = new FrameLayout(this);
            stage.setClipChildren(false);
            stage.setClipToPadding(false);

            FrameLayout infoHost = new FrameLayout(this);
            HeroCarouselState state = new HeroCarouselState(
                heroStyle, metaIds(heroItems), currentHeroVisibilityKey(), safeCount,
                (float) cardW, darkBg, root, stage, infoHost, radialWash, null, safeIdx
            );

            for (int i = 0; i < safeCount; i++) {
                final int idx = i;
                JSONObject sItem = heroItems.get(idx);
                String sId = sItem.optString("id", "");
                String sType = sItem.optString("type", "movie");
                String sTitle = sItem.optString("name", "Featured");
                String sPoster = sItem.optString("poster", "");
                String sBg = sItem.optString("background", sPoster);
                String sKicker = idx == 0 ? ("series".equals(sType) ? "New Season" : "Featured")
                    : ("Featured · " + ("series".equals(sType) ? "Series" : "Movie"));

                FrameLayout peekCard = new FrameLayout(this);
                peekCard.setBackground(roundedBg(Color.rgb(28, 33, 38), 20, Color.argb(38, 255, 255, 255), 1));
                peekCard.setClipToOutline(true);
                peekCard.setOutlineProvider(new android.view.ViewOutlineProvider() {
                    @Override
                    public void getOutline(View view, android.graphics.Outline outline) {
                        outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), dp(20));
                    }
                });

                ImageView img = new ImageView(this);
                img.setScaleType(ImageView.ScaleType.CENTER_CROP);
                peekCard.addView(img, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
                PosterLoader.load(img, !sBg.isEmpty() ? sBg : sPoster, Math.min(cardW * 2, 960));

                View cardShade = new View(this);
                cardShade.setBackground(new GradientDrawable(
                    GradientDrawable.Orientation.TOP_BOTTOM,
                    new int[]{Color.argb(72, 0, 0, 0), Color.TRANSPARENT, Color.argb(66, 0, 0, 0)}
                ));
                peekCard.addView(cardShade, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

                TextView kTv = label(sKicker.toUpperCase(Locale.US), 9, true, Color.argb(242, 255, 255, 255));
                kTv.setLetterSpacing(0.11f);
                kTv.setShadowLayer(6f, 0f, 1f, Color.argb(180, 0, 0, 0));
                FrameLayout.LayoutParams klp = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP | Gravity.START);
                klp.setMargins(dp(12), dp(10), 0, 0);
                peekCard.addView(kTv, klp);
                state.cardKickers.add(kTv);

                peekCard.setOnClickListener(v -> {
                    int cur = Math.floorMod(heroIndex, safeCount);
                    if (idx == cur) openCardTarget(sId, sType, sTitle, sPoster, sItem, false, null, null);
                    else showHero(idx, circularHeroOffset(idx, cur, safeCount));
                });

                state.cards.add(peekCard);
                stage.addView(peekCard, new FrameLayout.LayoutParams(cardW, peekCardH, Gravity.CENTER));
            }
            applyCarouselCardTransforms(state, 0f);
            heroCarouselState = state;
            col.addView(stage, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, stageH));

            infoHost.addView(buildCarouselHeroInfo(heroStyle, safeIdx, safeCount, darkBg), new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ));
            LinearLayout.LayoutParams ihLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            ihLp.topMargin = dp(6);
            col.addView(infoHost, ihLp);
            root.addView(col, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, cardH));

        } else if ("fanned-deck".equals(heroStyle)) {
            root.setBackgroundColor(Color.rgb(11, 17, 20));
            String activeArt = !poster.isEmpty() ? poster : bgUrl;

            ImageView glowImg = new ImageView(this);
            glowImg.setScaleType(ImageView.ScaleType.CENTER_CROP);
            glowImg.setAlpha(0.38f);
            glowImg.setScaleX(1.25f);
            glowImg.setScaleY(1.25f);
            if (android.os.Build.VERSION.SDK_INT >= 31) {
                glowImg.setRenderEffect(android.graphics.RenderEffect.createBlurEffect(
                    48f, 48f, Shader.TileMode.CLAMP
                ));
            }
            root.addView(glowImg, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, cardH));
            if (!activeArt.isEmpty()) PosterLoader.load(glowImg, activeArt, 360);

            View deckScrim = new View(this);
            if (darkBg) {
                int midBg = Color.argb(150, Color.red(bgColor), Color.green(bgColor), Color.blue(bgColor));
                deckScrim.setBackground(new GradientDrawable(
                    GradientDrawable.Orientation.TOP_BOTTOM,
                    new int[]{
                        Color.argb(176, 11, 17, 20),
                        Color.argb(60, 11, 17, 20),
                        Color.argb(220, 11, 17, 20),
                        midBg,
                        bgColor
                    }
                ));
            } else {
                deckScrim.setBackground(new GradientDrawable(
                    GradientDrawable.Orientation.TOP_BOTTOM,
                    new int[]{
                        Color.argb(176, 11, 17, 20),
                        Color.argb(60, 11, 17, 20),
                        Color.argb(224, 11, 17, 20),
                        Color.argb(242, 11, 17, 20)
                    }
                ));
            }
            root.addView(deckScrim, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, cardH));

            if (!darkBg) {
                View deckEdgeFade = new View(this);
                deckEdgeFade.setBackground(new GradientDrawable(
                    GradientDrawable.Orientation.TOP_BOTTOM,
                    new int[]{bgColor & 0x00FFFFFF, Color.argb(110, Color.red(bgColor), Color.green(bgColor), Color.blue(bgColor)), bgColor}
                ));
                root.addView(deckEdgeFade, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(22), Gravity.BOTTOM));
            }

            LinearLayout col = new LinearLayout(this);
            col.setOrientation(LinearLayout.VERTICAL);
            col.setGravity(Gravity.BOTTOM);
            col.setClipChildren(false);
            col.setClipToPadding(false);
            col.setPadding(0, topSafe + dp(6), 0, dp(darkBg ? 8 : 14));

            int stageH = Math.max(dp(208), Math.round(cardH * 0.54f));
            int deckH = stageH - dp(10);
            int deckW = Math.round(deckH * 0.80f);

            FrameLayout deckStage = new FrameLayout(this);
            deckStage.setClipChildren(false);
            deckStage.setClipToPadding(false);

            FrameLayout infoHost = new FrameLayout(this);
            HeroCarouselState state = new HeroCarouselState(
                heroStyle, metaIds(heroItems), currentHeroVisibilityKey(), safeCount,
                (float) deckW, darkBg, root, deckStage, infoHost, null, glowImg, safeIdx
            );

            for (int i = 0; i < safeCount; i++) {
                final int idx = i;
                JSONObject sItem = heroItems.get(idx);
                String sId = sItem.optString("id", "");
                String sType = sItem.optString("type", "movie");
                String sTitle = sItem.optString("name", "Featured");
                String sPoster = sItem.optString("poster", "");
                String sBg = sItem.optString("background", sPoster);

                FrameLayout deckCard = new FrameLayout(this);
                deckCard.setBackground(roundedBg(
                    Color.rgb(26, 35, 40),
                    18,
                    Color.argb(46, 255, 255, 255),
                    1
                ));
                deckCard.setClipToOutline(true);
                deckCard.setOutlineProvider(new android.view.ViewOutlineProvider() {
                    @Override
                    public void getOutline(View view, android.graphics.Outline outline) {
                        outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), dp(18));
                    }
                });

                ImageView img = new ImageView(this);
                img.setScaleType(ImageView.ScaleType.CENTER_CROP);
                deckCard.addView(img, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
                PosterLoader.load(img, !sPoster.isEmpty() ? sPoster : sBg, Math.min(deckW * 2, 720));

                View sheen = new View(this);
                sheen.setBackground(new GradientDrawable(
                    GradientDrawable.Orientation.TOP_BOTTOM,
                    new int[]{Color.argb(24, 255, 255, 255), Color.TRANSPARENT, Color.argb(122, 0, 0, 0)}
                ));
                deckCard.addView(sheen, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

                deckCard.setCameraDistance(density * 3600f);
                deckCard.setPivotX(deckW * 0.5f);
                deckCard.setPivotY(deckH * 0.75f);
                deckCard.setOnClickListener(v -> {
                    int cur = Math.floorMod(heroIndex, safeCount);
                    if (idx == cur) openCardTarget(sId, sType, sTitle, sPoster, sItem, false, null, null);
                    else showHero(idx, circularHeroOffset(idx, cur, safeCount));
                });

                state.cards.add(deckCard);
                deckStage.addView(deckCard, new FrameLayout.LayoutParams(deckW, deckH, Gravity.CENTER));
            }
            applyCarouselCardTransforms(state, 0f);
            heroCarouselState = state;
            col.addView(deckStage, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, stageH));

            infoHost.addView(buildCarouselHeroInfo(heroStyle, safeIdx, safeCount, darkBg), new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ));
            LinearLayout.LayoutParams ihLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            ihLp.topMargin = dp(6);
            col.addView(infoHost, ihLp);
            root.addView(col, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, cardH));

        } else {
            // 2. PORTRAIT FADE (seamless borderless fade into rows) vs 3. PORTRAIT ROUNDED (curved-bottom card + countdown rings)
            boolean isRounded = "portrait-rounded".equals(heroStyle);
            if (isRounded) {
                root.setPadding(0, 0, 0, dp(10));
                View halo = new View(this);
                int haloTop = Color.argb(60, 92, 72, 152);
                halo.setBackground(new GradientDrawable(
                    GradientDrawable.Orientation.TOP_BOTTOM,
                    new int[]{haloTop, bgColor}
                ));
                root.addView(halo, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, dp(52), Gravity.BOTTOM
                ));
            } else {
                root.setBackgroundColor(Color.rgb(8, 7, 12));
            }

            FrameLayout card = new FrameLayout(this);
            if (isRounded) {
                card.setBackgroundColor(Color.rgb(23, 19, 38));
                card.setElevation(dp(10));
                card.setClipToOutline(true);
                card.setOutlineProvider(new android.view.ViewOutlineProvider() {
                    @Override
                    public void getOutline(View view, android.graphics.Outline outline) {
                        outline.setRoundRect(0, -dp(28), view.getWidth(), view.getHeight(), dp(28));
                    }
                });
            }

            ImageView backdrop = new ImageView(this);
            backdrop.setScaleType(ImageView.ScaleType.CENTER_CROP);
            heroBackdropView = backdrop;
            card.addView(backdrop, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            String portraitArt = !poster.isEmpty() ? poster : bgUrl;
            int heroW = Math.max(screenW, cardH * 16 / 9);
            PosterLoader.load(backdrop, portraitArt, Math.min(heroW, 1280));

            View scrim = new View(this);
            if (isRounded) {
                scrim.setBackground(new GradientDrawable(
                    GradientDrawable.Orientation.TOP_BOTTOM,
                    new int[]{
                        Color.argb(122, 16, 13, 28),
                        Color.argb(12, 16, 13, 28),
                        Color.argb(132, 18, 14, 32),
                        Color.argb(224, 24, 18, 40),
                        Color.argb(246, 26, 20, 44)
                    }
                ));
            } else if (darkBg) {
                int midBg = Color.argb(188, Color.red(bgColor), Color.green(bgColor), Color.blue(bgColor));
                scrim.setBackground(new GradientDrawable(
                    GradientDrawable.Orientation.TOP_BOTTOM,
                    new int[]{
                        Color.argb(130, 8, 7, 12),
                        Color.argb(20, 8, 7, 12),
                        Color.argb(148, 8, 7, 12),
                        Color.argb(226, 8, 7, 12),
                        midBg,
                        bgColor
                    }
                ));
            } else {
                scrim.setBackground(new GradientDrawable(
                    GradientDrawable.Orientation.TOP_BOTTOM,
                    new int[]{
                        Color.argb(130, 8, 7, 12),
                        Color.argb(20, 8, 7, 12),
                        Color.argb(152, 8, 7, 12),
                        Color.argb(236, 8, 7, 12)
                    }
                ));
            }
            card.addView(scrim, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

            if (!isRounded && !darkBg) {
                View fadeEdge = new View(this);
                fadeEdge.setBackground(new GradientDrawable(
                    GradientDrawable.Orientation.TOP_BOTTOM,
                    new int[]{bgColor & 0x00FFFFFF, Color.argb(115, Color.red(bgColor), Color.green(bgColor), Color.blue(bgColor)), bgColor}
                ));
                card.addView(fadeEdge, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(24), Gravity.BOTTOM));
            }

            if (isRounded) {
                View rim = new View(this);
                GradientDrawable rimBg = new GradientDrawable();
                rimBg.setColor(Color.TRANSPARENT);
                rimBg.setCornerRadii(new float[]{0f, 0f, 0f, 0f, dp(28), dp(28), dp(28), dp(28)});
                rimBg.setStroke(dp(1), Color.argb(44, 255, 255, 255));
                rim.setBackground(rimBg);
                card.addView(rim, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            }

            // Top-right frosted status pill
            TextView kickerPill = label(kicker, 10, true, Color.argb(235, 255, 255, 255));
            kickerPill.setPadding(dp(11), dp(4), dp(11), dp(4));
            kickerPill.setBackground(roundedBg(Color.argb(176, 18, 16, 26), 999, Color.argb(38, 255, 255, 255), 1));
            FrameLayout.LayoutParams kLp = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP | Gravity.END);
            kLp.setMargins(0, topSafe + dp(10), dp(14), 0);
            card.addView(kickerPill, kLp);

            LinearLayout overlay = new LinearLayout(this);
            overlay.setOrientation(LinearLayout.VERTICAL);
            overlay.setGravity(Gravity.BOTTOM);
            overlay.setPadding(dp(18), dp(16), dp(18), dp(isRounded ? 16 : (darkBg ? 24 : 28)));

            if (!logoUrl.isEmpty()) {
                ImageView logoView = new ImageView(this);
                logoView.setScaleType(ImageView.ScaleType.FIT_START);
                logoView.setAdjustViewBounds(true);
                LinearLayout.LayoutParams llp = new LinearLayout.LayoutParams(dp(200), dp(44));
                llp.bottomMargin = dp(6);
                overlay.addView(logoView, llp);
                PosterLoader.load(logoView, logoUrl, dp(420));
            } else {
                TextView wordmark = buildHeroWordmark(title, title.length() > 14 ? 24 : 30, safeIdx, false);
                LinearLayout.LayoutParams wlp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                wlp.bottomMargin = dp(6);
                overlay.addView(wordmark, wlp);
            }

            BadgeWrapLayout pills = new BadgeWrapLayout(this, dp(6), dp(4));
            pills.setPadding(0, 0, 0, dp(8));
            if (!year.isEmpty()) pills.addView(buildHeroFrostedPill(year, false));
            pills.addView(buildHeroFrostedPill(typeLabel, false));
            if (!primaryGenre.isEmpty()) pills.addView(buildHeroFrostedPill(primaryGenre, false));
            if (!rating.isEmpty()) pills.addView(buildHeroFrostedPill(rating, true));
            overlay.addView(pills);

            if (hasActions) {
                LinearLayout actions = buildHeroActionRow(item, id, type, title, poster, year, rating, showWatch, showSave, showInfo, false);
                LinearLayout.LayoutParams alp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                if (showDescription || (showDots && safeCount > 1)) alp.bottomMargin = dp(8);
                overlay.addView(actions, alp);
            }

            if (showDescription || (showDots && safeCount > 1)) {
                LinearLayout bottomRow = new LinearLayout(this);
                bottomRow.setOrientation(LinearLayout.HORIZONTAL);
                bottomRow.setGravity(Gravity.BOTTOM);
                if (showDescription) {
                    String descText = !description.isEmpty() ? description : ("Stream " + title + " on TubeStream.");
                    TextView dView = label(descText, 11, false, Color.argb(208, 240, 242, 248));
                    dView.setMaxLines(2);
                    dView.setEllipsize(TextUtils.TruncateAt.END);
                    dView.setLineSpacing(dp(2), 1.0f);
                    LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
                    dlp.setMargins(0, 0, dp(10), 0);
                    bottomRow.addView(dView, dlp);
                } else {
                    bottomRow.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1f));
                }
                if (showDots && safeCount > 1) {
                    bottomRow.addView(buildHeroDotsRow(safeCount, safeIdx, isRounded ? "ring" : "pill"));
                }
                overlay.addView(bottomRow, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            }

            card.addView(overlay, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            card.setOnClickListener(v -> openCardTarget(id, type, title, poster, item, false, null, null));
            card.setOnLongClickListener(v -> {
                openDetailsDialog(id, type, title, poster, item);
                return true;
            });
            root.addView(card, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                isRounded ? Math.max(dp(200), cardH - dp(10)) : cardH
            ));
        }

        heroSlot.addView(root, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, cardH));
        // Every new card gets a full interval, and the timer never depends on onResume alone
        restartHeroTimer();
        if (heroSlot.getParent() == bodyContainer) setHomeFullBleed(true);

        if (heroSlideDir != 0) {
            root.setAlpha(0.72f);
            root.animate().alpha(1f).setDuration(240).start();
            if (heroBackdropView != null) {
                heroBackdropView.setScaleX(1.045f);
                heroBackdropView.setScaleY(1.045f);
                heroBackdropView.animate().scaleX(1f).scaleY(1f).setDuration(480).start();
            }
            heroSlideDir = 0;
        }
    }

    private void renderShelfItems(LinearLayout parent, List<JSONObject> items, String fallbackType) {
        int shelfRows = libraryStore.getShelfRows();
        if (shelfRows <= 1) {
            HorizontalScrollView hsv = new HorizontalScrollView(this);
            hsv.setHorizontalScrollBarEnabled(false);
            hsv.setNestedScrollingEnabled(false);
            hsv.setOverScrollMode(View.OVER_SCROLL_NEVER);
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            int limit = Math.min(items.size(), 16);
            for (int i = 0; i < limit; i++) {
                row.addView(posterCardFromMeta(items.get(i), fallbackType, false, 0));
            }
            hsv.addView(row);
            parent.addView(hsv);
            if (!items.isEmpty()) {
                String shelfKey = activeTab + "|" + fallbackType + "|" + items.get(0).optString("id", "");
                Integer x = shelfScrollMemory.get(shelfKey);
                if (x != null && x > 0) hsv.post(() -> hsv.scrollTo(x, 0));
                final int[] lastSavedX = {x != null ? x : 0};
                hsv.setOnScrollChangeListener((v, sx, sy, ox, oy) -> {
                    if (Math.abs(sx - lastSavedX[0]) > 24) {
                        lastSavedX[0] = sx;
                        shelfScrollMemory.put(shelfKey, sx);
                    }
                    PosterLoader.scheduleVisibilityCheck();
                });
            }
        } else {
            int maxItems = Math.min(items.size(), shelfRows * 3);
            renderPosterGrid(parent, items.subList(0, maxItems), fallbackType, null);
        }
    }

    // ==================== SEARCH & DISCOVER TAB ====================
    private void renderSearchTab() {
        LinearLayout searchBar = new LinearLayout(this);
        searchBar.setOrientation(LinearLayout.HORIZONTAL);
        searchBar.setGravity(Gravity.CENTER_VERTICAL);
        searchBar.setBackground(roundedBg(surfaceColor, 12, dividerColor, 1));
        searchBar.setPadding(dp(12), dp(4), dp(6), dp(4));

        EditText input = new EditText(this);
        input.setHint("Search movies, series...");
        input.setText(lastSearchQuery);
        input.setSingleLine(true);
        input.setImeOptions(EditorInfo.IME_ACTION_SEARCH);
        input.setTextSize(14f);
        input.setTextColor(textPrimary);
        input.setHintTextColor(textSecondary);
        input.setBackgroundColor(Color.TRANSPARENT);
        searchBar.addView(input, new LinearLayout.LayoutParams(0, dp(38), 1f));

        TextView clearBtn = label("×", 18, true, textSecondary);
        clearBtn.setPadding(dp(8), 0, dp(8), 0);
        clearBtn.setVisibility(lastSearchQuery.isEmpty() ? View.GONE : View.VISIBLE);
        searchBar.addView(clearBtn);

        Button goBtn = primaryRoundedButton("Go");
        goBtn.setTextSize(12f);
        goBtn.setPadding(dp(14), 0, dp(14), 0);
        searchBar.addView(goBtn, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(34)));

        searchBar.setVisibility(navSearchOpen ? View.GONE : View.VISIBLE);
        bodyContainer.addView(searchBar);

        LinearLayout recentSlot = new LinearLayout(this);
        recentSlot.setOrientation(LinearLayout.VERTICAL);
        bodyContainer.addView(recentSlot);

        LinearLayout contentSlot = new LinearLayout(this);
        contentSlot.setOrientation(LinearLayout.VERTICAL);
        bodyContainer.addView(contentSlot);

        final boolean[] suppressWatcher = {false};
        final Runnable renderRecents = () -> {
            recentSlot.removeAllViews();
            if (!lastSearchQuery.isEmpty()) return;
            List<String> recents = libraryStore.getRecentSearches();
            if (recents.isEmpty()) return;
            LinearLayout rHead = new LinearLayout(this);
            rHead.setOrientation(LinearLayout.HORIZONTAL);
            rHead.setGravity(Gravity.CENTER_VERTICAL);
            rHead.setPadding(0, dp(10), 0, dp(4));
            rHead.addView(label("Recent searches", 12, true, textSecondary),
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            Button clearRec = flatButton("Clear", textSecondary);
            clearRec.setTextSize(11f);
            clearRec.setOnClickListener(v -> {
                libraryStore.clearRecentSearches();
                recentSlot.removeAllViews();
            });
            rHead.addView(clearRec, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(28)));
            recentSlot.addView(rHead);

            HorizontalScrollView hsv = new HorizontalScrollView(this);
            hsv.setHorizontalScrollBarEnabled(false);
            LinearLayout chips = new LinearLayout(this);
            chips.setOrientation(LinearLayout.HORIZONTAL);
            for (String term : recents) {
                Button chip = outlineButton(term);
                chip.setTextSize(11f);
                chip.setOnClickListener(v -> {
                    suppressWatcher[0] = true;
                    input.setText(term);
                    input.setSelection(term.length());
                    suppressWatcher[0] = false;
                    lastSearchQuery = term;
                    libraryStore.addRecentSearch(term);
                    clearBtn.setVisibility(View.VISIBLE);
                    recentSlot.removeAllViews();
                    executeSearch(contentSlot, term);
                });
                LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(30));
                clp.setMargins(0, 0, dp(6), 0);
                chips.addView(chip, clp);
            }
            hsv.addView(chips);
            recentSlot.addView(hsv);
        };

        clearBtn.setOnClickListener(v -> {
            if (pendingSearchRunnable != null) main.removeCallbacks(pendingSearchRunnable);
            suppressWatcher[0] = true;
            input.setText("");
            suppressWatcher[0] = false;
            lastSearchQuery = "";
            clearBtn.setVisibility(View.GONE);
            renderRecents.run();
            renderDiscoverSection(contentSlot);
        });

        goBtn.setOnClickListener(v -> {
            if (pendingSearchRunnable != null) main.removeCallbacks(pendingSearchRunnable);
            hideKeyboard(input);
            String q = input.getText().toString().trim();
            if (q.isEmpty()) {
                lastSearchQuery = "";
                cancelActiveSearchRequests();
                clearBtn.setVisibility(View.GONE);
                renderRecents.run();
                renderDiscoverSection(contentSlot);
                return;
            }
            lastSearchQuery = q;
            libraryStore.addRecentSearch(q);
            clearBtn.setVisibility(View.VISIBLE);
            recentSlot.removeAllViews();
            executeSearch(contentSlot, q);
        });

        input.setOnEditorActionListener((v, actionId, event) -> {
            if (actionId == EditorInfo.IME_ACTION_SEARCH || actionId == EditorInfo.IME_ACTION_DONE) {
                goBtn.performClick();
                return true;
            }
            return false;
        });

        input.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}
            @Override
            public void afterTextChanged(Editable s) {
                if (suppressWatcher[0]) return;
                searchGeneration++;
                discoverGeneration++;
                if (pendingSearchRunnable != null) {
                    main.removeCallbacks(pendingSearchRunnable);
                    pendingSearchRunnable = null;
                }
                String q = s.toString().trim();
                clearBtn.setVisibility(q.isEmpty() ? View.GONE : View.VISIBLE);
                if (q.isEmpty()) {
                    lastSearchQuery = "";
                    renderRecents.run();
                    renderDiscoverSection(contentSlot);
                    return;
                }
                if (q.length() < 2) {
                    lastSearchQuery = "";
                    // Keep Discover & recents visible instead of flashing an empty warning on 1 character.
                    if (recentSlot.getChildCount() == 0) renderRecents.run();
                    if (contentSlot.getChildCount() == 0) renderDiscoverSection(contentSlot);
                    return;
                }
                pendingSearchRunnable = () -> {
                    if (!"search".equals(activeTab)) return;
                    lastSearchQuery = q;
                    recentSlot.removeAllViews();
                    executeSearch(contentSlot, q);
                };
                main.postDelayed(pendingSearchRunnable, 450L);
            }
        });

        if (!lastSearchQuery.isEmpty()) {
            executeSearch(contentSlot, lastSearchQuery);
        } else {
            renderRecents.run();
            renderDiscoverSection(contentSlot);
        }
    }

    private void cancelActiveSearchRequests() {
        synchronized (activeSearchFutures) {
            for (Future<?> f : activeSearchFutures) {
                try { f.cancel(true); } catch (Throwable ignored) {}
            }
            activeSearchFutures.clear();
        }
    }

    private void hideKeyboard(View view) {
        try {
            InputMethodManager imm = (InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE);
            if (imm != null && view != null) imm.hideSoftInputFromWindow(view.getWindowToken(), 0);
        } catch (Throwable ignored) {}
    }

    private void executeSearch(LinearLayout target, String query) {
        final int requestId = ++searchGeneration;
        cancelActiveSearchRequests();
        target.removeAllViews();

        LinearLayout top = new LinearLayout(this);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);
        top.setPadding(0, dp(10), 0, dp(6));
        top.addView(label("Results for \"" + query + "\"", 14, true, textPrimary),
            new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        Button backBtn = flatButton("Back to Discover", accentColor);
        backBtn.setTextSize(11f);
        backBtn.setOnClickListener(v -> {
            cancelActiveSearchRequests();
            lastSearchQuery = "";
            renderActiveTab();
        });
        top.addView(backBtn);
        target.addView(top);

        List<CatalogRef> searchRefs = collectSearchCatalogs();
        if (searchRefs.isEmpty()) {
            target.addView(label(
                "No enabled search source. Install a catalog addon or a CloudStream extension in Settings.",
                12, false, textSecondary
            ));
            return;
        }

        String statusStart = "Searching " + searchRefs.size() + " catalog" + (searchRefs.size() == 1 ? "" : "s") + "...";
        final TextView statusTv = label(statusStart, 12, false, textSecondary);
        statusTv.setPadding(0, 0, 0, dp(6));
        target.addView(statusTv);

        final LinearLayout resultsBox = new LinearLayout(this);
        resultsBox.setOrientation(LinearLayout.VERTICAL);
        target.addView(resultsBox);

        if (isFinishing() || isDestroyed() || searchExecutor.isShutdown()) return;
        searchExecutor.execute(() -> {
            CompletionService<StremioClient.Result<JSONObject>> ecs =
                new ExecutorCompletionService<>(searchFanoutPool);
            List<Future<StremioClient.Result<JSONObject>>> futures = new ArrayList<>();
            try {
                for (CatalogRef ref : searchRefs) {
                    Future<StremioClient.Result<JSONObject>> f = ecs.submit(() ->
                        client.fetchCatalog(ref.addon.manifestUrl, ref.type, ref.id, null, query)
                    );
                    futures.add(f);
                    synchronized (activeSearchFutures) {
                        activeSearchFutures.add(f);
                    }
                }
            } catch (Throwable ignored) {
            }

            List<JSONObject> found = new ArrayList<>();
            Set<String> seenIds = new HashSet<>();
            int failed = 0;
            int done = 0;
            // Extensions scrape websites, so they get longer than hosted addons
            boolean slow = false;
            for (CatalogRef ref : searchRefs) {
                slow |= app.tubestream.extension.cloudstream.CloudStreamAddon.isAddonUrl(ref.addon.manifestUrl);
            }
            long deadline = System.currentTimeMillis() + (slow ? 20000L : 5500L);

            for (int i = 0; i < futures.size(); i++) {
                if (requestId != searchGeneration || isFinishing() || isDestroyed()) break;
                long rem = Math.max(80L, deadline - System.currentTimeMillis());
                if (System.currentTimeMillis() >= deadline) break;
                Future<StremioClient.Result<JSONObject>> completed = null;
                try {
                    completed = ecs.poll(rem, TimeUnit.MILLISECONDS);
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                    break;
                }
                if (completed == null) break;
                done++;
                StremioClient.Result<JSONObject> res = null;
                try { res = completed.get(); } catch (Throwable ignored) {}
                if (res == null || res.data == null) {
                    failed++;
                    continue;
                }
                JSONArray metas = res.data.optJSONArray("metas");
                if (metas == null) continue;
                int addedNow = 0;
                for (int j = 0; j < metas.length(); j++) {
                    JSONObject m = metas.optJSONObject(j);
                    if (m == null) continue;
                    String id = m.optString("id", "");
                    String identity = m.optString("type", "movie") + ":" + id;
                    if (!id.isEmpty() && !seenIds.add(identity)) continue;
                    found.add(m);
                    addedNow++;
                }
                if (addedNow > 0) {
                    final List<JSONObject> snapshot = new ArrayList<>(found.subList(0, Math.min(found.size(), 36)));
                    main.post(() -> {
                        if (isFinishing() || isDestroyed() || !"search".equals(activeTab)
                            || requestId != searchGeneration) return;
                        statusTv.setText("Found " + snapshot.size() + " · checking remaining sources...");
                        resultsBox.removeAllViews();
                        renderPosterGrid(resultsBox, snapshot, "movie", null);
                    });
                }
            }

            synchronized (activeSearchFutures) {
                activeSearchFutures.removeAll(futures);
            }
            for (Future<?> f : futures) {
                try { f.cancel(true); } catch (Throwable ignored) {}
            }

            if (requestId != searchGeneration || isFinishing() || isDestroyed()) return;

            final List<JSONObject> finalList = new ArrayList<>(found.subList(0, Math.min(found.size(), 36)));
            final int finalFailed = failed;
            final int finalTotal = futures.size();
            main.post(() -> {
                if (isFinishing() || isDestroyed() || !"search".equals(activeTab)
                    || requestId != searchGeneration) return;
                if (finalList.isEmpty()) {
                    statusTv.setVisibility(View.GONE);
                    resultsBox.removeAllViews();
                    boolean isTimeoutOrFail = finalFailed >= finalTotal && finalTotal > 0;
                    String msg = isTimeoutOrFail
                        ? "Search sources timed out or could not be reached. Check your connection or try again."
                        : "No matches found across enabled catalogs.";
                    resultsBox.addView(label(msg, 13, false, textSecondary));
                    Button retryBtn = outlineButton("Retry search");
                    retryBtn.setOnClickListener(v -> executeSearch(target, query));
                    LinearLayout.LayoutParams rLp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT, dp(36)
                    );
                    rLp.setMargins(0, dp(10), 0, 0);
                    resultsBox.addView(retryBtn, rLp);
                    return;
                }
                statusTv.setText(finalList.size() + " result" + (finalList.size() == 1 ? "" : "s"));
                resultsBox.removeAllViews();
                renderPosterGrid(resultsBox, finalList, "movie", null);
            });
        });
    }

    private void renderDiscoverSection(LinearLayout target) {
        target.removeAllViews();
        target.addView(sectionHeader("Discover"));

        if (addons.isEmpty()) {
            target.addView(label("Install a Stremio addon in Settings to browse Discover catalogs.", 13, false, textSecondary));
            return;
        }

        // Dynamic catalog type filter (All / Movies / Series + any custom addon types like Anime, TV)
        List<String> extraTypes = new ArrayList<>();
        for (CatalogRef cr : collectCatalogs("all", true)) {
            if (!"movie".equals(cr.type) && !"series".equals(cr.type) && !extraTypes.contains(cr.type)) {
                extraTypes.add(cr.type);
            }
        }
        List<String[]> typeOpts = new ArrayList<>();
        typeOpts.add(new String[]{"all", "All"});
        typeOpts.add(new String[]{"movie", "Movies"});
        typeOpts.add(new String[]{"series", "Series"});
        for (String et : extraTypes) {
            String cap = et.length() > 1 ? Character.toUpperCase(et.charAt(0)) + et.substring(1) : et.toUpperCase();
            typeOpts.add(new String[]{et, cap});
        }
        target.addView(segmentedRow(
            typeOpts.toArray(new String[0][]),
            discoverType,
            val -> {
                discoverType = val;
                discoverCatalogIdx = 0;
                renderDiscoverSection(target);
            }
        ));

        List<CatalogRef> catalogs = collectCatalogs(discoverType);
        if (catalogs.isEmpty()) {
            target.addView(label("No matching catalogs for this filter.", 13, false, textSecondary));
            return;
        }
        if (discoverCatalogIdx >= catalogs.size()) discoverCatalogIdx = 0;

        // Catalog Source & Sort spinners side-by-side
        LinearLayout controls = new LinearLayout(this);
        controls.setOrientation(LinearLayout.HORIZONTAL);
        controls.setPadding(0, dp(8), 0, dp(6));

        String[] sourceNames = new String[catalogs.size()];
        for (int i = 0; i < catalogs.size(); i++) sourceNames[i] = catalogs.get(i).label;
        Spinner sourceSpinner = styledSpinner(sourceNames, discoverCatalogIdx);
        LinearLayout.LayoutParams sLp = new LinearLayout.LayoutParams(0, dp(38), 1.35f);
        sLp.setMargins(0, 0, dp(6), 0);
        controls.addView(sourceSpinner, sLp);

        final String[] sortKeys = {"featured", "rating", "newest"};
        final String[] sortLabels = {"Featured", "Top rated", "Newest"};
        int sortIdx = "rating".equals(discoverSort) ? 1 : ("newest".equals(discoverSort) ? 2 : 0);
        Spinner sortSpinner = styledSpinner(sortLabels, sortIdx);
        controls.addView(sortSpinner, new LinearLayout.LayoutParams(0, dp(38), 1f));
        target.addView(controls);

        // Genre chips row
        HorizontalScrollView genreScroll = new HorizontalScrollView(this);
        genreScroll.setHorizontalScrollBarEnabled(false);
        genreScroll.setPadding(0, dp(2), 0, dp(8));
        LinearLayout genreRow = new LinearLayout(this);
        genreRow.setOrientation(LinearLayout.HORIZONTAL);
        for (String g : DISCOVER_GENRES) {
            boolean active = g.equals(discoverGenre);
            Button chip = new Button(this);
            chip.setText(g);
            chip.setAllCaps(false);
            chip.setTextSize(11f);
            chip.setTextColor(active ? onAccentColor : textPrimary);
            chip.setIncludeFontPadding(false);
            chip.setGravity(Gravity.CENTER);
            chip.setMinHeight(0);
            chip.setMinimumHeight(0);
            chip.setMinWidth(0);
            chip.setMinimumWidth(0);
            chip.setPadding(dp(12), dp(5), dp(12), dp(5));
            chip.setBackground(roundedBg(active ? accentColor : surfaceColor, 10, active ? 0 : dividerColor, active ? 0 : 1));
            chip.setOnClickListener(v -> {
                discoverGenre = g;
                renderDiscoverSection(target);
            });
            LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(30));
            clp.setMargins(0, 0, dp(6), 0);
            genreRow.addView(chip, clp);
        }
        genreScroll.addView(genreRow);
        target.addView(genreScroll);

        LinearLayout gridSlot = new LinearLayout(this);
        gridSlot.setOrientation(LinearLayout.VERTICAL);
        target.addView(gridSlot);

        CatalogRef chosen = catalogs.get(discoverCatalogIdx);
        loadDiscoverGrid(gridSlot, chosen);

        sourceSpinner.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            boolean init = true;
            @Override
            public void onItemSelected(AdapterView<?> parent, View view, int pos, long id) {
                if (init) { init = false; return; }
                discoverCatalogIdx = pos;
                loadDiscoverGrid(gridSlot, catalogs.get(pos));
            }
            @Override public void onNothingSelected(AdapterView<?> parent) {}
        });

        sortSpinner.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            boolean init = true;
            @Override
            public void onItemSelected(AdapterView<?> parent, View view, int pos, long id) {
                if (init) { init = false; return; }
                discoverSort = sortKeys[pos];
                if (catalogs.isEmpty()) return;
                int safeIdx = Math.max(0, Math.min(discoverCatalogIdx, catalogs.size() - 1));
                discoverCatalogIdx = safeIdx;
                loadDiscoverGrid(gridSlot, catalogs.get(safeIdx));
            }
            @Override public void onNothingSelected(AdapterView<?> parent) {}
        });
    }

    private void loadDiscoverGrid(LinearLayout gridSlot, CatalogRef ref) {
        final int requestId = ++discoverGeneration;
        gridSlot.removeAllViews();
        gridSlot.addView(label("Loading " + ref.label + "...", 12, false, textSecondary));
        final String genre = "All".equals(discoverGenre) ? null : discoverGenre;
        final String sort = discoverSort;

        safeExec(() -> {
            StremioClient.Result<JSONObject> res =
                client.fetchCatalog(ref.addon.manifestUrl, ref.type, ref.id, genre, null);
            JSONArray metas = res.data != null ? res.data.optJSONArray("metas") : null;
            List<JSONObject> list = new ArrayList<>();
            if (metas != null) {
                for (int i = 0; i < metas.length(); i++) {
                    JSONObject m = metas.optJSONObject(i);
                    if (m != null) list.add(m);
                }
            }
            if ("rating".equals(sort)) {
                list.sort((a, b) -> Double.compare(parseRating(b.optString("imdbRating", "0")), parseRating(a.optString("imdbRating", "0"))));
            } else if ("newest".equals(sort)) {
                list.sort((a, b) -> Integer.compare(parseYear(b.optString("releaseInfo", "0")), parseYear(a.optString("releaseInfo", "0"))));
            }
            final String errMsg = (res.data == null && res.error != null) ? res.error : null;
            main.post(() -> {
                if (isFinishing() || isDestroyed() || !"search".equals(activeTab)
                    || requestId != discoverGeneration) return;
                gridSlot.removeAllViews();
                if (list.isEmpty()) {
                    if (errMsg != null && !errMsg.isEmpty()) {
                        gridSlot.addView(label("Couldn't load " + ref.label + ": " + errMsg, 13, false, textSecondary));
                        Button retry = outlineButton("Retry");
                        retry.setOnClickListener(v -> loadDiscoverGrid(gridSlot, ref));
                        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.WRAP_CONTENT, dp(34)
                        );
                        rlp.setMargins(0, dp(8), 0, 0);
                        gridSlot.addView(retry, rlp);
                    } else {
                        gridSlot.addView(label("No titles found for this filter.", 13, false, textSecondary));
                    }
                    return;
                }
                renderPosterGrid(gridSlot, list.subList(0, Math.min(list.size(), 30)), ref.type, null);
            });
        });
    }

    // ==================== LIBRARY TAB ====================
    private void renderContinueWatching(LinearLayout parent, List<LibraryStore.ProgressItem> cw) {
        if (cw.isEmpty()) return;
        parent.addView(homeSectionHeader("Continue watching"));
        HorizontalScrollView hsv = new HorizontalScrollView(this);
        hsv.setHorizontalScrollBarEnabled(false);
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        for (LibraryStore.ProgressItem p : cw) {
            int pct = p.durationMs > 0 ? (int) Math.min(100, (p.positionMs * 100L) / p.durationMs) : 0;
            boolean nextUp = p.positionMs == 0L;
            String episode = p.episodeLabel != null ? p.episodeLabel : "";
            JSONObject o = new JSONObject();
            try {
                o.put("id", p.metaId);
                o.put("type", p.type);
                o.put("name", p.name);
                o.put("poster", p.poster);
                o.put("releaseInfo", nextUp ? "Next: " + episode
                    : !episode.isEmpty() ? episode : pct + "% watched");
            } catch (Throwable ignored) {}
            FrameLayout cell = new FrameLayout(this);
            cell.addView(posterCardFromMeta(o, p.type, false, nextUp ? 0 : Math.max(4, pct), true, p.videoId, p.episodeLabel));
            TextView dismiss = label("×", 13, true, Color.WHITE);
            dismiss.setGravity(Gravity.CENTER);
            dismiss.setBackground(roundedBg(Color.argb(200, 18, 18, 22), 12, 0, 0));
            dismiss.setContentDescription("Remove " + p.name + " from Continue watching");
            dismiss.setOnClickListener(v -> {
                libraryStore.removeProgressOfTitle(p.metaId);
                renderActiveTab();
            });
            FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(dp(22), dp(22), Gravity.TOP | Gravity.END);
            lp.setMargins(0, dp(4), dp(12), 0);
            cell.addView(dismiss, lp);
            row.addView(cell);
        }
        hsv.addView(row);
        parent.addView(hsv);
    }

    private void renderLibraryTab() {
        main.removeCallbacks(downloadsPollRunnable);
        libraryDownloadsWrap = null;
        int savedCount = libraryStore.getSavedItems().size();
        int watchingCount = libraryStore.getContinueWatching().size();
        int downloadCount = libraryStore.getDownloads().size();
        bodyContainer.addView(segmentedRow(
            new String[][]{
                {"watching", "Watching " + watchingCount},
                {"saved", "Saved " + savedCount},
                {"downloads", downloadCount > 0 ? "Downloads " + downloadCount : "Downloads"}
            },
            libraryTab,
            val -> {
                libraryTab = val;
                renderActiveTab();
                if (mainScroll != null) mainScroll.scrollTo(0, 0);
            }
        ));
        bodyContainer.addView(spacer(12));
        if ("watching".equals(libraryTab)) renderLibraryWatching();
        else if ("downloads".equals(libraryTab)) renderLibraryDownloadsTab();
        else renderLibrarySaved();
    }

    private void renderLibrarySaved() {
        List<LibraryStore.SavedItem> allSaved = new ArrayList<>(libraryStore.getSavedItems());
        boolean connected = app.tubestream.extension.tracking.TrackerSyncManager.hasAnyConnected();

        boolean finishedView = "finished".equals(libraryFilter);
        boolean suggestView = "suggest".equals(libraryFilter);
        List<LibraryStore.SavedItem> saved = new ArrayList<>();
        for (LibraryStore.SavedItem si : finishedView ? libraryStore.getFinished() : allSaved) {
            boolean isSeries = "series".equalsIgnoreCase(si.type) || "anime".equalsIgnoreCase(si.type);
            if ("movies".equals(libraryFilter) && isSeries) continue;
            if ("series".equals(libraryFilter) && !isSeries) continue;
            if ("plan".equals(libraryFilter) && !"plantowatch".equals(si.list)) continue;
            saved.add(si);
        }

        String libSort = libraryStore.getLibrarySort();
        if ("title".equals(libSort)) {
            saved.sort((a, b) -> (a.name != null ? a.name : "").compareToIgnoreCase(b.name != null ? b.name : ""));
        } else if ("year".equals(libSort)) {
            saved.sort((a, b) -> Integer.compare(parseYear(b.year != null ? b.year : "0"), parseYear(a.year != null ? a.year : "0")));
        }

        {
            // The chips share the width, so none of them is ever cut off
            LinearLayout typeRow = new LinearLayout(this);
            typeRow.setGravity(Gravity.CENTER_VERTICAL);
            String[][] types = {{"suggest", "Suggestions"}, {"movies", "Movies"}, {"series", "Series"},
                {"plan", "Plan to watch"}, {"finished", "Finished"}};
            for (int i = 0; i < types.length; i++) {
                String[] type = types[i];
                TextView chip = libraryChip(type[1], type[0].equals(libraryFilter), () -> {
                    libraryFilter = type[0];
                    renderActiveTab();
                    if ("finished".equals(type[0]) && connected && !finishedSynced) {
                        finishedSynced = true;
                        syncLibraryNow();
                    }
                });
                chip.setSingleLine(true);
                chip.setTextSize(11f);
                chip.setPadding(dp(4), 0, dp(4), 0);
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, dp(32), 1f);
                lp.setMargins(0, 0, i == types.length - 1 ? 0 : dp(4), 0);
                typeRow.addView(chip, lp);
            }
            bodyContainer.addView(typeRow);
            if (suggestView) {
                renderSuggestions(connected);
                return;
            }
            LinearLayout sortRow = new LinearLayout(this);
            sortRow.setGravity(Gravity.CENTER_VERTICAL);
            sortRow.setPadding(dp(2), dp(6), 0, 0);
            sortRow.addView(label(saved.size() + (saved.size() == 1 ? " title" : " titles"), 12, false, textSecondary),
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            String sortName = "title".equals(libSort) ? "A–Z" : "year".equals(libSort) ? "Year" : "Recent";
            Button sort = flatButton(sortName + " ▾", textSecondary);
            sort.setTextSize(12f);
            sort.setContentDescription("Sort by: " + sortName);
            sort.setOnClickListener(v -> {
                String[] keys = {"recent", "title", "year"};
                new AlertDialog.Builder(this)
                    .setTitle("Sort by")
                    .setItems(new String[]{"Recent", "A–Z", "Year"}, (dialog, which) -> {
                        libraryStore.setLibrarySort(keys[which]);
                        renderActiveTab();
                    })
                    .show();
            });
            sortRow.addView(sort);
            if (connected) {
                Button sync = flatButton(librarySyncing ? "…" : "↻", accentColor);
                sync.setTextSize(18f);
                sync.setEnabled(!librarySyncing);
                sync.setContentDescription(librarySyncing ? "Syncing" : "Sync now");
                sync.setOnClickListener(v -> syncLibraryNow());
                sortRow.addView(sync, new LinearLayout.LayoutParams(dp(36), dp(36)));
            }
            bodyContainer.addView(sortRow);
        }

        bodyContainer.addView(spacer(10));

        if (finishedView && saved.isEmpty()) {
            if (connected) {
                bodyContainer.addView(emptyState("bookmark", "Nothing finished yet",
                    "Movies and series you finish show up here after a sync.", "Sync now", this::syncLibraryNow));
            } else {
                bodyContainer.addView(emptyState("bookmark", "Connect Simkl or Trakt",
                    "Your finished movies and series come from your tracking service.", "Connect", () -> {
                        switchTab("settings");
                        openSettingsPage("tracking");
                    }));
            }
            return;
        }
        if (!finishedView && allSaved.isEmpty()) {
            bodyContainer.addView(emptyState("bookmark", "Nothing saved yet",
                "Tap Save on any movie or series to keep it here.", "Browse Home", () -> switchTab("home")));
            return;
        }
        if (saved.isEmpty()) {
            bodyContainer.addView(emptyState("bookmark", "No matches in this filter",
                "Try another filter to see the rest of your library.", "Show movies", () -> {
                    libraryFilter = "movies";
                    renderActiveTab();
                }));
            return;
        }
        List<View> cards = new ArrayList<>();
        for (LibraryStore.SavedItem si : saved) {
            JSONObject o = new JSONObject();
            try {
                o.put("id", si.id);
                o.put("type", si.type);
                o.put("name", si.name);
                o.put("poster", savedPoster(si));
                o.put("releaseInfo", si.year != null ? si.year : "");
            } catch (Throwable ignored) {}
            View card = posterCardFromMeta(o, si.type, true, 0);
            addRatingBadge(card, libraryStore.getUserRating(si.id));
            // A finished title may not be saved, so it keeps the plain long-press for details
            if (!finishedView) card.setOnLongClickListener(v -> {
                showSavedActions(si, o);
                return true;
            });
            cards.add(card);
        }
        renderCardGrid(bodyContainer, cards);
    }

    /** The user's own score (from the app, Trakt or SIMKL) in the corner of a cover. */
    private void addRatingBadge(View card, int rating) {
        if (rating <= 0 || !(card instanceof ViewGroup)) return;
        View cover = ((ViewGroup) card).getChildAt(0);
        if (!(cover instanceof FrameLayout)) return;
        TextView badge = label("★ " + rating, 11, true, Color.WHITE);
        badge.setIncludeFontPadding(false);
        badge.setPadding(dp(6), dp(3), dp(6), dp(3));
        badge.setBackground(roundedBg(Color.argb(205, 18, 18, 22), 8, 0, 0));
        badge.setContentDescription("Your rating: " + rating + " out of 10");
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP | Gravity.START);
        lp.setMargins(dp(5), dp(5), 0, 0);
        ((FrameLayout) cover).addView(badge, lp);
    }

    /** A Movies and a Series row for each connected tracker, ranked from the user's own scores. */
    private void renderSuggestions(boolean connected) {
        bodyContainer.addView(spacer(8));
        if (!connected) {
            bodyContainer.addView(emptyState("bookmark", "Connect Simkl or Trakt",
                "Suggestions are built from the titles you rate and finish.", "Connect", () -> {
                    switchTab("settings");
                    openSettingsPage("tracking");
                }));
            return;
        }
        LinearLayout head = new LinearLayout(this);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.addView(label(suggesting ? "Finding titles for you…" : "Ranked by your ratings", 12, false, textSecondary),
            new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        Button refresh = flatButton(suggesting ? "…" : "↻", accentColor);
        refresh.setTextSize(18f);
        refresh.setEnabled(!suggesting);
        refresh.setContentDescription("Refresh suggestions");
        refresh.setOnClickListener(v -> refreshSuggestions());
        head.addView(refresh, new LinearLayout.LayoutParams(dp(36), dp(36)));
        bodyContainer.addView(head);

        boolean stale = false;
        for (app.tubestream.extension.tracking.TrackerId id : app.tubestream.extension.tracking.TrackerId.values()) {
            app.tubestream.extension.tracking.TrackerStatus status =
                app.tubestream.extension.tracking.TrackerSyncManager.getStatus(id);
            if (!status.getConnected()) continue;
            String service = id == app.tubestream.extension.tracking.TrackerId.TRAKT ? "Trakt" : "Simkl";
            if (app.tubestream.extension.tracking.Recommendations.isStale(this, id)) stale |= suggestTried.add(id.getKey());
            for (boolean movies : new boolean[]{true, false}) {
                bodyContainer.addView(sectionHeader(service + (movies ? " · Movies" : " · Series")));
                List<JSONObject> items =
                    app.tubestream.extension.tracking.Recommendations.cached(this, id, movies);
                if (!items.isEmpty()) {
                    renderShelfItems(bodyContainer, items, movies ? "movie" : "series");
                } else {
                    String why = suggesting ? "Loading…"
                        : app.tubestream.extension.tracking.Recommendations.hasResult(this, id)
                            ? "Nothing yet. Rate or finish a few " + (movies ? "movies" : "series") + ", then refresh."
                            : "Couldn't get suggestions. Tap ↻ to try again.";
                    bodyContainer.addView(label(why, 12, false, textSecondary));
                }
            }
        }
        if (stale) main.post(this::refreshSuggestions);
    }

    private void refreshSuggestions() {
        if (suggesting) return;
        suggesting = true;
        safeExec(() -> {
            boolean failed = false;
            try {
                for (app.tubestream.extension.tracking.TrackerId id : app.tubestream.extension.tracking.TrackerId.values()) {
                    if (!app.tubestream.extension.tracking.TrackerSyncManager.getStatus(id).getConnected()) continue;
                    // Fresh ratings and finished titles first, so the ranking uses them
                    app.tubestream.extension.tracking.TrackerSyncManager.syncNow(id);
                    failed |= !app.tubestream.extension.tracking.Recommendations.build(this, id);
                }
            } catch (Throwable t) {
                failed = true;
            }
            final boolean problem = failed;
            main.post(() -> {
                suggesting = false;
                if (isFinishing() || isDestroyed()) return;
                if (problem) Toast.makeText(this, "Some suggestions couldn't be loaded.", Toast.LENGTH_SHORT).show();
                if ("library".equals(activeTab) && activeDetails == null) renderActiveTab();
            });
        });
        if ("library".equals(activeTab) && activeDetails == null) renderActiveTab();
    }

    private TextView libraryChip(String text, boolean active, Runnable onClick) {
        TextView chip = label(text, 12, active, active ? onAccentColor : textPrimary);
        chip.setGravity(Gravity.CENTER);
        chip.setPadding(dp(7), 0, dp(7), 0);
        chip.setBackground(pressable(roundedBg(active ? accentColor : surfaceColor, 999,
            active ? 0 : dividerColor, active ? 0 : 1)));
        chip.setOnClickListener(v -> onClick.run());
        return chip;
    }

    private LinearLayout.LayoutParams chipMargins() {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(32));
        lp.setMargins(0, 0, dp(6), 0);
        return lp;
    }

    private void syncLibraryNow() {
        if (librarySyncing) return;
        librarySyncing = true;
        renderActiveTab();
        safeExec(() -> {
            StringBuilder result = new StringBuilder();
            try {
                for (app.tubestream.extension.tracking.TrackerId id : app.tubestream.extension.tracking.TrackerId.values()) {
                    if (!app.tubestream.extension.tracking.TrackerSyncManager.getStatus(id).getConnected()) continue;
                    if (result.length() > 0) result.append('\n');
                    result.append(app.tubestream.extension.tracking.TrackerSyncManager.syncNow(id).getMessage());
                }
            } catch (Throwable t) {
                result.append("Sync failed. Check your connection and try again.");
            }
            main.post(() -> {
                librarySyncing = false;
                if (isFinishing() || isDestroyed()) return;
                Toast.makeText(this, result.toString(), Toast.LENGTH_LONG).show();
                if ("library".equals(activeTab) && activeDetails == null) renderActiveTab();
            });
        });
    }

    private app.tubestream.extension.tracking.MediaRef libraryRef(String id, String type, String name, String year) {
        return app.tubestream.extension.tracking.MediaRef.parse(id, null, type, name, year, null);
    }

    /** Long-press on a saved title. */
    private void showSavedActions(LibraryStore.SavedItem item, JSONObject meta) {
        boolean watched = libraryStore.isWatched(item.id);
        String[] actions = {"Open details", watched ? "Mark as not watched" : "Mark as watched", "Remove from library"};
        new AlertDialog.Builder(this)
            .setTitle(item.name)
            .setItems(actions, (dialog, which) -> {
                if (which == 0) {
                    openDetailsDialog(item.id, item.type, item.name, savedPoster(item), meta);
                    return;
                }
                if (which == 1) {
                    libraryStore.setWatched(item.id, !watched);
                    app.tubestream.extension.tracking.TrackerSyncManager.pushWatchedAsync(
                        libraryRef(item.id, item.type, item.name, item.year), !watched);
                } else {
                    libraryStore.removeSaved(item.id, item.type);
                    app.tubestream.extension.tracking.TrackerSyncManager.pushWatchlistAsync(
                        libraryRef(item.id, item.type, item.name, item.year), false);
                }
                renderActiveTab();
            })
            .show();
    }

    private void renderLibraryWatching() {
        List<LibraryStore.ProgressItem> watching = libraryStore.getContinueWatching();
        if (watching.isEmpty()) {
            bodyContainer.addView(emptyState("bookmark", "Nothing in progress",
                "Titles you start watching appear here.", "Browse Home", () -> switchTab("home")));
            return;
        }
        List<View> cards = new ArrayList<>();
        for (LibraryStore.ProgressItem p : watching) {
            int pct = p.durationMs > 0 ? (int) Math.min(100, (p.positionMs * 100L) / p.durationMs) : 0;
            boolean nextUp = p.positionMs == 0L;
            String episode = p.episodeLabel != null ? p.episodeLabel : "";
            JSONObject o = new JSONObject();
            try {
                o.put("id", p.metaId);
                o.put("type", p.type);
                o.put("name", p.name);
                o.put("poster", p.poster);
                o.put("releaseInfo", nextUp ? "Next: " + episode
                    : !episode.isEmpty() ? episode : pct + "% watched");
            } catch (Throwable ignored) {}
            View card = posterCardFromMeta(o, p.type, true, nextUp ? 0 : Math.max(4, pct), true,
                p.videoId, p.episodeLabel);
            card.setOnLongClickListener(v -> {
                new AlertDialog.Builder(this)
                    .setTitle(p.name)
                    .setItems(new String[]{"Open details", "Remove from Continue watching"}, (dialog, which) -> {
                        if (which == 0) {
                            openDetailsDialog(p.metaId, p.type, p.name, p.poster, o);
                        } else {
                            libraryStore.removeProgressOfTitle(p.metaId);
                            renderActiveTab();
                        }
                    })
                    .show();
                return true;
            });
            cards.add(card);
        }
        renderCardGrid(bodyContainer, cards);
    }

    private void renderLibraryDownloadsTab() {
        final boolean wifiOnly = libraryStore.getWifiOnlyDownloads();
        bodyContainer.addView(toggleRow("Download on Wi-Fi only", "New downloads wait for Wi-Fi", wifiOnly,
            v -> libraryStore.setWifiOnlyDownloads(v)));
        bodyContainer.addView(spacer(8));
        libraryDownloadsWrap = new LinearLayout(this);
        libraryDownloadsWrap.setOrientation(LinearLayout.VERTICAL);
        bodyContainer.addView(libraryDownloadsWrap);
        if (refreshLibraryDownloads()) {
            main.postDelayed(downloadsPollRunnable, 1500L);
        }
    }

    private void renderCardGrid(LinearLayout parent, List<View> cards) {
        final int cols = responsiveGridCols();
        final int gap = dp(isTabletWidth() ? 6 : 4);
        LinearLayout row = null;
        for (int i = 0; i < cards.size(); i++) {
            int col = i % cols;
            if (col == 0) {
                row = new LinearLayout(this);
                LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                rlp.setMargins(0, 0, 0, dp(isTabletWidth() ? 14 : 10));
                parent.addView(row, rlp);
            }
            LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            clp.setMargins(col == 0 ? 0 : gap, 0, col == cols - 1 ? 0 : gap, 0);
            row.addView(cards.get(i), clp);
        }
        int rem = cards.size() % cols;
        if (row != null && rem != 0) {
            for (int j = rem; j < cols; j++) {
                LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(0, 1, 1f);
                slp.setMargins(j == 0 ? 0 : gap, 0, j == cols - 1 ? 0 : gap, 0);
                row.addView(new View(this), slp);
            }
        }
    }

    /** Titles synced from a tracker may carry only an IMDb id, which is enough to find a cover. */
    private static String savedPoster(LibraryStore.SavedItem item) {
        if (item.poster != null && !item.poster.isEmpty()) return item.poster;
        if (item.id != null && item.id.matches("tt\\d+")) {
            return "https://images.metahub.space/poster/medium/" + item.id + "/img";
        }
        return "";
    }

    private void addOnboardingStep(
        LinearLayout parent, boolean done, String stepNum, String title, String subtitle, Runnable onTap
    ) {
        LinearLayout stepRow = new LinearLayout(this);
        stepRow.setOrientation(LinearLayout.HORIZONTAL);
        stepRow.setGravity(Gravity.CENTER_VERTICAL);
        stepRow.setPadding(dp(2), dp(9), dp(2), dp(9));
        HostUiBridge.applyBoundedRipple(stepRow);

        TextView badge = label(done ? "✓" : stepNum, 11, true, Color.WHITE);
        badge.setIncludeFontPadding(false);
        badge.setGravity(Gravity.CENTER);
        badge.setBackground(roundedBg(done ? Color.parseColor("#22C55E") : accentColor, 11, 0, 0));
        LinearLayout.LayoutParams bLp = new LinearLayout.LayoutParams(dp(22), dp(22));
        bLp.setMargins(0, 0, dp(10), 0);
        stepRow.addView(badge, bLp);

        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);
        texts.addView(label(title, 13, true, textPrimary));
        texts.addView(label(subtitle, 11, false, done ? Color.parseColor("#22C55E") : textSecondary));
        stepRow.addView(texts, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        ImageView chev = new ImageView(this);
        chev.setImageDrawable(UiIcons.get("chevron", textSecondary));
        stepRow.addView(chev, new LinearLayout.LayoutParams(dp(16), dp(16)));

        stepRow.setOnClickListener(v -> onTap.run());
        parent.addView(stepRow);
    }

    /** Refreshes the Downloads list inside Library tab. Returns true if any download is still active. */
    private boolean refreshLibraryDownloads() {
        if (libraryDownloadsWrap == null) return false;
        libraryDownloadsWrap.removeAllViews();

        List<LibraryStore.DownloadRecord> records = libraryStore.getDownloads();
        if (records.isEmpty()) {
            libraryDownloadsWrap.addView(emptyState("download", "No downloads",
                "Open a title, then use the ⋮ button on a source to save it offline.", null, null));
            return false;
        }

        DownloadManager dm = (DownloadManager) getSystemService(Context.DOWNLOAD_SERVICE);
        boolean hasActive = false;

        for (LibraryStore.DownloadRecord rec : records) {
            int status = -1;
            long downloaded = 0L;
            long total = -1L;
            int reason = 0;
            if (dm != null) {
                Cursor c = null;
                try {
                    DownloadManager.Query q = new DownloadManager.Query().setFilterById(rec.downloadId);
                    c = dm.query(q);
                    if (c != null && c.moveToFirst()) {
                        status = c.getInt(c.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS));
                        downloaded = c.getLong(c.getColumnIndexOrThrow(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR));
                        total = c.getLong(c.getColumnIndexOrThrow(DownloadManager.COLUMN_TOTAL_SIZE_BYTES));
                        reason = c.getInt(c.getColumnIndexOrThrow(DownloadManager.COLUMN_REASON));
                    }
                } catch (Throwable ignored) {
                } finally {
                    if (c != null) try { c.close(); } catch (Throwable ignored) {}
                }
            }

            boolean isActive = status == DownloadManager.STATUS_RUNNING
                || status == DownloadManager.STATUS_PENDING
                || status == DownloadManager.STATUS_PAUSED;
            if (isActive) hasActive = true;

            LinearLayout card = settingsCard();
            card.setPadding(dp(12), dp(10), dp(12), dp(10));
            LinearLayout.LayoutParams cLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            );
            cLp.setMargins(0, 0, 0, dp(8));
            card.setLayoutParams(cLp);

            LinearLayout topRow = new LinearLayout(this);
            topRow.setOrientation(LinearLayout.HORIZONTAL);
            topRow.setGravity(Gravity.CENTER_VERTICAL);
            TextView titleTv = label(
                rec.title != null && !rec.title.isEmpty() ? rec.title : rec.fileName,
                13, true, textPrimary
            );
            titleTv.setSingleLine(true);
            titleTv.setEllipsize(TextUtils.TruncateAt.END);
            topRow.addView(titleTv, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            String statusLabel;
            int statusColor = textSecondary;
            int pct = (total > 0L) ? (int) Math.min(100L, (downloaded * 100L) / total) : -1;
            if (status == DownloadManager.STATUS_SUCCESSFUL) {
                statusLabel = "Completed";
                statusColor = Color.rgb(74, 222, 128);
            } else if (status == DownloadManager.STATUS_RUNNING) {
                statusLabel = pct >= 0 ? ("Downloading " + pct + "%") : "Downloading…";
                statusColor = accentColor;
            } else if (status == DownloadManager.STATUS_PENDING) {
                statusLabel = "Queued";
            } else if (status == DownloadManager.STATUS_PAUSED) {
                statusLabel = (reason == DownloadManager.PAUSED_QUEUED_FOR_WIFI)
                    ? "Waiting for Wi-Fi"
                    : "Paused";
            } else if (status == DownloadManager.STATUS_FAILED) {
                statusLabel = "Failed";
                statusColor = Color.rgb(248, 113, 113);
            } else {
                statusLabel = "Removed";
            }
            TextView stTv = label(statusLabel, 11, true, statusColor);
            stTv.setPadding(dp(8), 0, 0, 0);
            topRow.addView(stTv);
            card.addView(topRow);

            String meta = (rec.quality != null && !rec.quality.isEmpty() ? rec.quality + " · " : "")
                + (rec.addonName != null && !rec.addonName.isEmpty() ? rec.addonName : "HTTP");
            if (downloaded > 0L || total > 0L) {
                meta += " · " + formatDownloadBytes(downloaded)
                    + (total > 0L ? (" / " + formatDownloadBytes(total)) : "");
            }
            TextView metaTv = label(meta, 11, false, textSecondary);
            metaTv.setSingleLine(true);
            metaTv.setEllipsize(TextUtils.TruncateAt.END);
            metaTv.setPadding(0, dp(2), 0, dp(6));
            card.addView(metaTv);

            if (isActive) {
                ProgressBar bar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
                bar.setMax(100);
                bar.setIndeterminate(pct < 0);
                if (pct >= 0) bar.setProgress(pct);
                bar.setProgressTintList(ColorStateList.valueOf(accentColor));
                bar.setProgressBackgroundTintList(ColorStateList.valueOf(dividerColor));
                LinearLayout.LayoutParams bLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(6));
                bLp.setMargins(0, 0, 0, dp(8));
                card.addView(bar, bLp);
            }

            LinearLayout actions = new LinearLayout(this);
            actions.setOrientation(LinearLayout.HORIZONTAL);
            actions.setGravity(Gravity.END);
            if (status == DownloadManager.STATUS_SUCCESSFUL && dm != null) {
                final long dlId = rec.downloadId;
                Button playBtn = primaryRoundedButton("Play");
                playBtn.setTextSize(11f);
                playBtn.setPadding(dp(14), 0, dp(14), 0);
                playBtn.setOnClickListener(v -> openCompletedDownload(dm, dlId));
                LinearLayout.LayoutParams pLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(30));
                pLp.setMargins(0, 0, dp(6), 0);
                actions.addView(playBtn, pLp);
            }
            final long rmId = rec.downloadId;
            final boolean rmCancel = isActive;
            Button rmBtn = outlineButton(rmCancel ? "Cancel" : "Remove");
            rmBtn.setTextSize(11f);
            rmBtn.setPadding(dp(12), 0, dp(12), 0);
            rmBtn.setOnClickListener(v -> {
                if (dm != null) {
                    try { dm.remove(rmId); } catch (Throwable ignored) {}
                }
                libraryStore.removeDownload(rmId);
                refreshLibraryDownloads();
            });
            actions.addView(rmBtn, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(30)));
            card.addView(actions);
            libraryDownloadsWrap.addView(card);
        }
        return hasActive;
    }

    private void openCompletedDownload(DownloadManager dm, long downloadId) {
        try {
            Uri uri = dm.getUriForDownloadedFile(downloadId);
            if (uri == null) {
                Toast.makeText(this, "Downloaded file not found.", Toast.LENGTH_SHORT).show();
                return;
            }
            Intent view = new Intent(Intent.ACTION_VIEW);
            view.setDataAndType(uri, "video/*");
            view.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            startActivity(view);
        } catch (Throwable t) {
            Toast.makeText(this, "No video app found to open this file.", Toast.LENGTH_SHORT).show();
        }
    }

    private static String formatDownloadBytes(long bytes) {
        if (bytes <= 0L) return "0 MB";
        double mb = bytes / (1024.0 * 1024.0);
        if (mb >= 1024.0) return String.format(java.util.Locale.US, "%.2f GB", mb / 1024.0);
        if (mb >= 10.0) return Math.round(mb) + " MB";
        return String.format(java.util.Locale.US, "%.1f MB", mb);
    }

    // ==================== SETTINGS TAB (ORGANIZED HUB + 6 SUB-PAGES) ====================
    private String settingsHeaderTitle(String page) {
        if (page == null) return "Settings";
        switch (page) {
            case "appearance": return "Appearance";
            case "home": return "Home & Layout";
            case "addons": return "Addons & Sources";
            case "cloudstream": return "CloudStream";
            case "nuvio_plugins": return "Plugins";
            case "pencarimovie": return "Built-in PencariMovie";
            case "telegram": return "Telegram";
            case "torrent": return "P2P Torrents";
            case "account": return "Account & Backup";
            case "tracking": return "Tracking";
            case "playback": return "Playback & Player";
            case "languages": return "Audio & Subtitles";
            case "data": return "Data & Storage";
            case "updates": return "About & Updates";
            default: return "Settings";
        }
    }

    private String formatBytes(long bytes) {
        if (bytes < 1024L) return bytes + " B";
        double kb = bytes / 1024.0;
        if (kb < 1024.0) return String.format(java.util.Locale.US, "%.0f KB", kb);
        return String.format(java.util.Locale.US, "%.1f MB", kb / 1024.0);
    }

    private String themeDisplayName(String mode) {
        if ("dark".equals(mode)) return "Dark";
        if ("amoled".equals(mode)) return "AMOLED";
        if ("light".equals(mode)) return "Light";
        if ("material".equals(mode)) return "Material";
        if (CustomColors.MODE.equals(mode)) return "Custom";
        return "Auto (" + (darkMode ? "Dark" : "Light") + ")";
    }

    private String streamSortDisplay(String sort) {
        if ("recommended".equals(sort)) return "Best";
        if ("smallest".equals(sort) || "size".equals(sort)) return "Smallest";
        if ("largest".equals(sort)) return "Largest";
        if ("cached".equals(sort)) return "Cached";
        if ("addon".equals(sort)) return "Addon";
        if ("priority".equals(sort)) return "Priority";
        return "Quality";
    }

    private void refreshCacheStatsAsync(Runnable onDone) {
        safeExec(() -> {
            long[] p = PosterLoader.getCacheStats(this);
            long[] c = StremioClient.getCacheStats(this);
            cachedPosterFiles = p[0];
            cachedPosterBytes = p[1];
            cachedCatalogFiles = c[0];
            cachedCatalogBytes = c[1];
            cachedStatsLoaded = true;
            cachedPosterStats = p[0] + " files · " + formatBytes(p[1]);
            cachedCatalogStats = c[0] + " files · " + formatBytes(c[1]);
            cachedStorageSummary = formatBytes(p[1] + c[1]);
            main.post(() -> {
                if (!isFinishing() && !isDestroyed() && onDone != null) onDone.run();
            });
        });
    }

    private void renderSettingsTab() {
        if (settingsPage == null) {
            renderSettingsRoot();
            return;
        }
        switch (settingsPage) {
            case "appearance": renderAppearancePage(); break;
            case "home": renderHomePage(); break;
            case "addons": renderAddonsPage(); break;
            case "cloudstream": renderCloudStreamPage(); break;
            case "nuvio_plugins": renderNuvioPluginsPage(); break;
            case "pencarimovie": renderPencariMoviePage(); break;
            case "telegram": renderTelegramPage(); break;
            case "torrent": renderTorrentPage(); break;
            case "account": renderAccountPage(); break;
            case "tracking": renderTrackingPage(); break;
            case "playback": renderPlaybackPage(); break;
            case "languages": renderLanguagePage(); break;
            case "updates": renderUpdatesPage(); break;
            default: renderDataPage(); break;
        }
    }

    private void openSettingsPage(String page) {
        cloudStreamRepo = null;
        nuvioPluginRepo = null;
        nuvioPluginQuery = "";
        if ("home".equals(page) && !"home".equals(settingsPage)) {
            homeLayoutTab = "hero";
        }
        if ("appearance".equals(page) && !"appearance".equals(settingsPage)) {
            appearanceTab = "theme";
        }
        settingsPage = page;
        scrollMemory.remove(screenKey());
        renderActiveTab();
        if (mainScroll != null) mainScroll.scrollTo(0, 0);
    }

    private static final class SettingsHubRow {
        final String icon;
        final String title;
        final String subtitle;
        final String pillText;
        final String pillTone; // "", "ok", "warn", "accent"
        final boolean isStorageRow;
        final Runnable onClick;

        SettingsHubRow(
            String icon, String title, String subtitle,
            String pillText, String pillTone, boolean isStorageRow, Runnable onClick
        ) {
            this.icon = icon;
            this.title = title;
            this.subtitle = subtitle;
            this.pillText = pillText;
            this.pillTone = pillTone == null ? "" : pillTone;
            this.isStorageRow = isStorageRow;
            this.onClick = onClick;
        }
    }

    private static final class SettingsHubSection {
        final String label;
        final List<SettingsHubRow> items;

        SettingsHubSection(String label, List<SettingsHubRow> items) {
            this.label = label;
            this.items = items;
        }
    }

    private TextView settingsSectionLabel(String text, boolean isFirst) {
        TextView tv = label(text.toUpperCase(java.util.Locale.US), 11, true, textSecondary);
        tv.setLetterSpacing(0.06f);
        tv.setPadding(dp(6), dp(isFirst ? 8 : 16), dp(6), dp(7));
        return tv;
    }

    private LinearLayout settingsHubCard() {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable bg = new GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            darkMode
                ? new int[]{withAlpha(surface2Color, 200), withAlpha(surfaceColor, 232)}
                : new int[]{surfaceColor, surfaceColor}
        );
        bg.setCornerRadius(dp(22));
        bg.setStroke(dp(1), darkMode ? Color.argb(26, 255, 255, 255) : dividerColor);
        card.setBackground(bg);
        card.setPadding(dp(5), dp(5), dp(5), dp(5));
        return card;
    }

    private TextView settingsStatusPill(String text, String tone) {
        int bgColor;
        int borderColor;
        int fgColor;
        if ("ok".equals(tone)) {
            bgColor = darkMode ? Color.argb(36, 52, 211, 153) : Color.argb(30, 16, 185, 129);
            borderColor = darkMode ? Color.argb(72, 52, 211, 153) : Color.argb(72, 16, 185, 129);
            fgColor = Color.parseColor(darkMode ? "#6EE7B7" : "#047857");
        } else if ("warn".equals(tone)) {
            bgColor = darkMode ? Color.argb(38, 251, 191, 36) : Color.argb(36, 245, 158, 11);
            borderColor = darkMode ? Color.argb(86, 251, 191, 36) : Color.argb(86, 245, 158, 11);
            fgColor = Color.parseColor(darkMode ? "#FDE68A" : "#B45309");
        } else if ("accent".equals(tone)) {
            bgColor = withAlpha(accentColor, darkMode ? 46 : 26);
            borderColor = withAlpha(accentColor, darkMode ? 88 : 68);
            if (darkMode) {
                int r = (int) (Color.red(accentColor) * 0.48f + 255 * 0.52f);
                int g = (int) (Color.green(accentColor) * 0.48f + 255 * 0.52f);
                int b = (int) (Color.blue(accentColor) * 0.48f + 255 * 0.52f);
                fgColor = Color.rgb(r, g, b);
            } else {
                fgColor = accentColor;
            }
        } else {
            bgColor = darkMode ? Color.argb(128, 24, 24, 34) : Color.argb(14, 0, 0, 0);
            borderColor = darkMode ? Color.argb(26, 255, 255, 255) : Color.argb(26, 0, 0, 0);
            fgColor = darkMode ? Color.parseColor("#D4D6E4") : Color.parseColor("#3F3F46");
        }

        TextView pill = label(text, 10, true, fgColor);
        pill.setFontFeatureSettings("tnum");
        pill.setIncludeFontPadding(false);
        pill.setSingleLine(true);
        pill.setEllipsize(TextUtils.TruncateAt.END);
        pill.setMaxWidth(dp(116));
        pill.setPadding(dp(8), dp(3), dp(8), dp(3));
        pill.setBackground(roundedBg(bgColor, 99, borderColor, 1));
        return pill;
    }

    private View settingsHubRowView(SettingsHubRow item, TextView[] storagePillRef) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinimumHeight(dp(56));
        row.setPadding(dp(9), dp(10), dp(9), dp(10));
        row.setBackground(roundedBg(Color.TRANSPARENT, 16, 0, 0));
        HostUiBridge.applyBoundedRipple(row);

        // Unified accent-derived 36dp rounded-11 icon badge
        ImageView badge = new ImageView(this);
        int iconFg = darkMode
            ? Color.rgb(
                (int) (Color.red(accentColor) * 0.72f + 255 * 0.28f),
                (int) (Color.green(accentColor) * 0.72f + 255 * 0.28f),
                (int) (Color.blue(accentColor) * 0.72f + 255 * 0.28f)
            )
            : accentColor;
        badge.setImageDrawable(UiIcons.get(item.icon, iconFg));
        badge.setPadding(dp(9), dp(9), dp(9), dp(9));
        badge.setBackground(roundedBg(
            withAlpha(accentColor, darkMode ? 41 : 26),
            11,
            withAlpha(accentColor, darkMode ? 87 : 62),
            1
        ));
        LinearLayout.LayoutParams bLp = new LinearLayout.LayoutParams(dp(36), dp(36));
        bLp.setMargins(0, 0, dp(11), 0);
        row.addView(badge, bLp);

        // Flexible body column — never squeezes titles into multi-line wraps
        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);
        TextView titleTv = label(item.title, 14, true, textPrimary);
        titleTv.setSingleLine(true);
        titleTv.setEllipsize(TextUtils.TruncateAt.END);
        titleTv.setIncludeFontPadding(false);
        texts.addView(titleTv);
        TextView subTv = label(item.subtitle, 11, false, textSecondary);
        subTv.setSingleLine(true);
        subTv.setEllipsize(TextUtils.TruncateAt.END);
        subTv.setPadding(0, dp(2), 0, 0);
        texts.addView(subTv);
        LinearLayout.LayoutParams textLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        textLp.setMargins(0, 0, dp(8), 0);
        row.addView(texts, textLp);

        // Right cluster: optional short status pill + chevron
        LinearLayout right = new LinearLayout(this);
        right.setOrientation(LinearLayout.HORIZONTAL);
        right.setGravity(Gravity.CENTER_VERTICAL);
        if (item.pillText != null && !item.pillText.isEmpty()) {
            TextView pill = settingsStatusPill(item.pillText, item.pillTone);
            if (item.isStorageRow && storagePillRef != null) {
                storagePillRef[0] = pill;
            }
            LinearLayout.LayoutParams pLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
            );
            pLp.setMargins(0, 0, dp(5), 0);
            right.addView(pill, pLp);
        }
        ImageView chev = new ImageView(this);
        chev.setImageDrawable(UiIcons.get("chevron", withAlpha(textSecondary, 150)));
        right.addView(chev, new LinearLayout.LayoutParams(dp(15), dp(15)));
        row.addView(right, new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ));

        row.setOnClickListener(v -> item.onClick.run());
        return row;
    }

    private void renderSettingsRoot() {
        int enabledAddons = 0;
        for (LoadedAddon a : addons) {
            if (addonStore.isEnabled(a.manifestUrl)) enabledAddons++;
        }
        List<HomeRow> allRows = homeRows();
        allRows.removeIf(r -> CONTINUE_ROW.equals(r.key));
        int totalCatalogs = allRows.size();
        int visibleCatalogs = 0;
        for (HomeRow r : allRows) {
            if (shownOnHome(r)) visibleCatalogs++;
        }

        // Dynamic Plugins badge & tone
        NuvioPluginStore nuvioStore = NuvioPluginStore.getInstance(this);
        int nuvioRepoCount = nuvioStore.getRepos().size();
        int nuvioEnabledCount = 0;
        for (NuvioScraper s : nuvioStore.getEnabledScrapers()) {
            if (s.getHasCachedScript()) nuvioEnabledCount++;
        }
        String nuvioBadge;
        String nuvioTone = "";
        if (!nuvioStore.hasUserConsent() && nuvioRepoCount > 0) {
            nuvioBadge = "Consent needed";
            nuvioTone = "warn";
        } else if (nuvioEnabledCount > 0) {
            nuvioBadge = nuvioEnabledCount + " active";
            nuvioTone = "ok";
        } else if (nuvioRepoCount > 0) {
            nuvioBadge = nuvioRepoCount + " repo" + (nuvioRepoCount == 1 ? "" : "s");
        } else {
            nuvioBadge = "Add plugin";
        }

        // Dynamic PencariMovie pill
        String pencariRaw = pencariMovieBadge();
        String pencariPill = "Ready (auto)".equals(pencariRaw) ? "Ready" : pencariRaw;
        String pencariTone = ("Ready".equals(pencariPill) || "Running".equals(pencariPill)) ? "ok" : "";

        // Dynamic Telegram subtitle + short pill (keeps long mode/video text in subtitle)
        String tgRaw = telegramBadge();
        String tgSubtitle;
        String tgPill;
        String tgTone = "";
        if (tgRaw != null && tgRaw.contains("videos")) {
            tgSubtitle = tgRaw;
            tgPill = "Connected";
            tgTone = "ok";
        } else if (tgRaw != null && tgRaw.contains("Saved")) {
            tgSubtitle = tgRaw;
            tgPill = "Saved";
        } else {
            tgSubtitle = "Zero-host MTProto streaming";
            tgPill = (tgRaw == null || tgRaw.isEmpty()) ? "Not set up" : tgRaw;
        }

        // Dynamic Account & Backup subtitle + short pill (moves email to subtitle)
        boolean gConnected = app.tubestream.extension.account.SecureTokenStore.isGoogleConnected(this);
        String gEmail = app.tubestream.extension.account.SecureTokenStore.getGoogleEmail(this);
        String gSubtitle = gConnected && gEmail != null && !gEmail.isEmpty()
            ? gEmail
            : "Google Drive app folder auto-restore";
        String gPill = gConnected ? "Synced" : "Not signed in";
        String gTone = gConnected ? "ok" : "";

        // Dynamic Tracking pill & tone
        app.tubestream.extension.tracking.TrackerStatus traktSt =
            app.tubestream.extension.tracking.TrackerSyncManager.getStatus(app.tubestream.extension.tracking.TrackerId.TRAKT);
        app.tubestream.extension.tracking.TrackerStatus simklSt =
            app.tubestream.extension.tracking.TrackerSyncManager.getStatus(app.tubestream.extension.tracking.TrackerId.SIMKL);
        boolean trackerConnected = traktSt.getConnected() || simklSt.getConnected();
        boolean traktIssue = traktSt.getConnected() && (traktSt.getLastErrorCode() != 0 || !traktSt.getLastError().isEmpty());
        boolean simklIssue = simklSt.getConnected() && (simklSt.getLastErrorCode() != 0 || !simklSt.getLastError().isEmpty());
        boolean trackerNeedsAttention = traktIssue || simklIssue;
        int trackerIssueCode = traktIssue ? traktSt.getLastErrorCode() : (simklIssue ? simklSt.getLastErrorCode() : 0);
        String trackerPill = trackerNeedsAttention
            ? ((trackerIssueCode > 0 && trackerIssueCode != 401) ? ("HTTP " + trackerIssueCode) : "Check sign-in")
            : app.tubestream.extension.tracking.TrackerSyncManager.connectedSummary();
        String trackerTone = trackerNeedsAttention ? "warn" : (trackerConnected ? "ok" : "");

        // Dynamic Updates subtitle + short version pill (moves build # & SHA to subtitle)
        String buildSub = "Build " + app.tubestream.extension.update.AppUpdateChecker.buildNumberLabel()
            + " · " + app.tubestream.extension.update.AppUpdateChecker.shortShaLabel();
        String updatePill = pendingUpdateInfo != null
            ? "Update ready"
            : app.tubestream.extension.update.AppUpdateChecker.versionDisplay();

        // Build the 5 categorized sections (General, Sources, Playback, Account & Tracking, Storage & Updates)
        final List<SettingsHubSection> sections = new ArrayList<>();

        List<SettingsHubRow> generalItems = new ArrayList<>();
        generalItems.add(new SettingsHubRow(
            "palette", "Appearance",
            "Theme, typography · " + themeDisplayName(libraryStore.getThemeMode()) + " · " + libraryStore.getPosterWidthLabel(),
            "", "", false, () -> openSettingsPage("appearance")
        ));
        generalItems.add(new SettingsHubRow(
            "home", "Home & Layout",
            "Shelf rows, hero and catalog",
            totalCatalogs > 0
                ? (visibleCatalogs + "/" + totalCatalogs)
                : (libraryStore.getShelfRows() + (libraryStore.getShelfRows() == 1 ? " row" : " rows")),
            "accent", false, () -> openSettingsPage("home")
        ));
        sections.add(new SettingsHubSection("General", generalItems));

        List<SettingsHubRow> sourceItems = new ArrayList<>();
        sourceItems.add(new SettingsHubRow(
            "puzzle", "Addons & Sources",
            "Install, reorder and test manifests",
            enabledAddons + " active",
            enabledAddons > 0 ? "ok" : "", false, () -> openSettingsPage("addons")
        ));
        sourceItems.add(new SettingsHubRow(
            "cloud", "CloudStream",
            "Repositories and extensions",
            app.tubestream.extension.cloudstream.CloudStreamBridge.installedExtensions().size() + " installed",
            "", false, () -> openSettingsPage("cloudstream")
        ));
        sourceItems.add(new SettingsHubRow(
            "puzzle", "Plugins",
            "Find streams with plugin repos",
            nuvioBadge, nuvioTone, false, () -> openSettingsPage("nuvio_plugins")
        ));
        if (isPencariMovieAvailable()) {
            sourceItems.add(new SettingsHubRow(
                "server", "Built-in PencariMovie",
                "Embedded local server",
                pencariPill, pencariTone, false, () -> openSettingsPage("pencarimovie")
            ));
        }
        sourceItems.add(new SettingsHubRow(
            "send", "Telegram",
            tgSubtitle, tgPill, tgTone, false, () -> openSettingsPage("telegram")
        ));
        sourceItems.add(new SettingsHubRow(
            "zap", "P2P Torrents",
            "Opt-in libtorrent streaming (HTTP always ranks first)",
            torrentBadge(), libraryStore.getTorrentEnabled() ? "cyan" : "neutral", false,
            () -> openSettingsPage("torrent")
        ));
        sections.add(new SettingsHubSection("Sources", sourceItems));

        List<SettingsHubRow> playbackItems = new ArrayList<>();
        playbackItems.add(new SettingsHubRow(
            "play_circle", "Playback & Player",
            (libraryStore.getInstantPlayEnabled() ? "Instant Play · " : "")
                + streamSortDisplay(libraryStore.getStreamSort()) + " · " + libraryStore.getDoubleTapSeekSec() + "s",
            "", "", false, () -> openSettingsPage("playback")
        ));
        playbackItems.add(new SettingsHubRow(
            "captions", "Audio & Subtitles",
            "Languages, text size, color & position",
            languageLabel(libraryStore.getSubLang()), "", false, () -> openSettingsPage("languages")
        ));
        sections.add(new SettingsHubSection("Playback", playbackItems));

        List<SettingsHubRow> accountItems = new ArrayList<>();
        accountItems.add(new SettingsHubRow(
            "user", "Account & Backup",
            gSubtitle, gPill, gTone, false, () -> openSettingsPage("account")
        ));
        accountItems.add(new SettingsHubRow(
            "sync", "Tracking",
            "Trakt & SIMKL two-way sync",
            trackerPill, trackerTone, false, () -> openSettingsPage("tracking")
        ));
        sections.add(new SettingsHubSection("Account & Tracking", accountItems));

        List<SettingsHubRow> storageItems = new ArrayList<>();
        storageItems.add(new SettingsHubRow(
            "storage", "Data & Storage",
            "Backup, restore & cache cleanup",
            cachedStorageSummary, "", true, () -> openSettingsPage("data")
        ));
        storageItems.add(new SettingsHubRow(
            "update", "About & Updates",
            buildSub, updatePill, "accent", false, () -> openSettingsPage("updates")
        ));
        sections.add(new SettingsHubSection("Storage & Updates", storageItems));

        // Quick Search Bar (filters in-place so typing never dismisses the keyboard)
        final LinearLayout searchWrap = new LinearLayout(this);
        searchWrap.setOrientation(LinearLayout.HORIZONTAL);
        searchWrap.setGravity(Gravity.CENTER_VERTICAL);
        searchWrap.setMinimumHeight(dp(40));
        searchWrap.setPadding(dp(12), 0, dp(8), 0);
        final int searchBg = darkMode ? Color.argb(143, 24, 24, 34) : Color.argb(12, 0, 0, 0);
        final int searchBorderIdle = darkMode ? Color.argb(26, 255, 255, 255) : dividerColor;
        final int searchBorderFocus = withAlpha(accentColor, 166);
        searchWrap.setBackground(roundedBg(searchBg, 14, searchBorderIdle, 1));

        ImageView searchIcon = new ImageView(this);
        searchIcon.setImageDrawable(UiIcons.get("search", textSecondary));
        LinearLayout.LayoutParams siLp = new LinearLayout.LayoutParams(dp(15), dp(15));
        siLp.setMargins(0, 0, dp(10), 0);
        searchWrap.addView(searchIcon, siLp);

        final EditText searchInput = new EditText(this);
        searchInput.setHint("Search settings");
        searchInput.setHintTextColor(withAlpha(textSecondary, 185));
        searchInput.setTextColor(textPrimary);
        searchInput.setTextSize(13f);
        searchInput.setSingleLine(true);
        searchInput.setBackground(null);
        searchInput.setImeOptions(EditorInfo.IME_ACTION_SEARCH);
        searchInput.setInputType(InputType.TYPE_CLASS_TEXT);
        searchInput.setPadding(0, dp(9), 0, dp(9));
        searchInput.setText(settingsSearchQuery);
        searchInput.setSelection(searchInput.getText().length());
        searchInput.setOnFocusChangeListener((v, hasFocus) ->
            searchWrap.setBackground(roundedBg(searchBg, 14, hasFocus ? searchBorderFocus : searchBorderIdle, 1))
        );
        searchWrap.addView(searchInput, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        final ImageView clearBtn = new ImageView(this);
        clearBtn.setImageDrawable(UiIcons.get("close", textSecondary));
        clearBtn.setPadding(dp(6), dp(6), dp(6), dp(6));
        clearBtn.setVisibility(settingsSearchQuery.trim().isEmpty() ? View.GONE : View.VISIBLE);
        clearBtn.setContentDescription("Clear search");
        HostUiBridge.applyBoundedRipple(clearBtn);
        clearBtn.setOnClickListener(v -> searchInput.setText(""));
        searchWrap.addView(clearBtn, new LinearLayout.LayoutParams(dp(26), dp(26)));

        LinearLayout.LayoutParams swLp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        );
        swLp.setMargins(0, dp(2), 0, dp(6));
        bodyContainer.addView(searchWrap, swLp);

        final LinearLayout sectionsContainer = new LinearLayout(this);
        sectionsContainer.setOrientation(LinearLayout.VERTICAL);
        bodyContainer.addView(sectionsContainer, new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ));

        final TextView[] storagePillRef = new TextView[1];
        final Runnable rebuildSections = () -> {
            sectionsContainer.removeAllViews();
            storagePillRef[0] = null;
            String q = settingsSearchQuery == null ? "" : settingsSearchQuery.trim().toLowerCase(java.util.Locale.US);
            int totalShown = 0;
            int renderedSecCount = 0;

            for (SettingsHubSection sec : sections) {
                List<SettingsHubRow> matched = new ArrayList<>();
                for (SettingsHubRow it : sec.items) {
                    if (q.isEmpty()
                        || it.title.toLowerCase(java.util.Locale.US).contains(q)
                        || it.subtitle.toLowerCase(java.util.Locale.US).contains(q)
                        || (it.pillText != null && it.pillText.toLowerCase(java.util.Locale.US).contains(q))) {
                        matched.add(it);
                    }
                }
                if (matched.isEmpty()) continue;
                totalShown += matched.size();

                sectionsContainer.addView(settingsSectionLabel(sec.label, renderedSecCount == 0));
                renderedSecCount++;

                LinearLayout card = settingsHubCard();
                for (int i = 0; i < matched.size(); i++) {
                    if (i > 0) {
                        View div = new View(this);
                        div.setBackgroundColor(darkMode ? Color.argb(17, 255, 255, 255) : dividerColor);
                        LinearLayout.LayoutParams dLp = new LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, dp(1))
                        );
                        dLp.setMargins(dp(56), 0, dp(12), 0);
                        card.addView(div, dLp);
                    }
                    card.addView(settingsHubRowView(matched.get(i), storagePillRef));
                }
                sectionsContainer.addView(card);
            }

            if (totalShown == 0) {
                LinearLayout emptyCard = settingsHubCard();
                emptyCard.setPadding(dp(16), dp(22), dp(16), dp(22));
                TextView emptyTv = label("No settings match \"" + settingsSearchQuery.trim() + "\".", 12, false, textSecondary);
                emptyTv.setGravity(Gravity.CENTER);
                emptyCard.addView(emptyTv);
                LinearLayout.LayoutParams eLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
                );
                eLp.setMargins(0, dp(10), 0, 0);
                sectionsContainer.addView(emptyCard, eLp);
            }

            TextView footer = label(
                "TubeStream · " + app.tubestream.extension.update.AppUpdateChecker.currentBuildLabel(),
                10, false, withAlpha(textSecondary, 184)
            );
            footer.setTypeface(Typeface.MONOSPACE);
            footer.setGravity(Gravity.CENTER);
            footer.setPadding(dp(8), dp(18), dp(8), dp(8));
            sectionsContainer.addView(footer);
            applyTypographyToTree(sectionsContainer);
        };

        searchInput.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}
            @Override public void afterTextChanged(Editable s) {
                settingsSearchQuery = s == null ? "" : s.toString();
                clearBtn.setVisibility(settingsSearchQuery.trim().isEmpty() ? View.GONE : View.VISIBLE);
                rebuildSections.run();
            }
        });

        rebuildSections.run();

        refreshCacheStatsAsync(() -> {
            if ("settings".equals(activeTab) && settingsPage == null && storagePillRef[0] != null) {
                storagePillRef[0].setText(cachedStorageSummary);
            }
        });
    }

    private void maybeRunSilentUpdateCheck() {
        if (!app.tubestream.extension.update.AppUpdateChecker.shouldRunSilentCheck(this)) return;
        safeExec(() -> {
            app.tubestream.extension.update.AppUpdateChecker.CheckResult res =
                app.tubestream.extension.update.AppUpdateChecker.checkForUpdate(this, false);
            if (res.getOk() && res.getUpdate() != null) {
                pendingUpdateInfo = res.getUpdate();
                updateStatusNote = res.getMessage();
                main.post(() -> {
                    if (isFinishing() || isDestroyed()) return;
                    renderBottomNav();
                    if ("settings".equals(activeTab) && (settingsPage == null || "updates".equals(settingsPage))) {
                        renderActiveTab();
                    }
                });
            }
        });
    }

    private void checkUpdatesNow(boolean manual) {
        if (updateChecking) return;
        updateChecking = true;
        updateStatusNote = "Checking GitHub Releases…";
        if ("settings".equals(activeTab) && "updates".equals(settingsPage)) renderActiveTab();
        safeExec(() -> {
            app.tubestream.extension.update.AppUpdateChecker.CheckResult res =
                app.tubestream.extension.update.AppUpdateChecker.checkForUpdate(this, manual);
            updateChecking = false;
            lastUpdateCheckFailed = !res.getOk();
            pendingUpdateInfo = res.getOk() ? res.getUpdate() : pendingUpdateInfo;
            updateStatusNote = res.getMessage();
            main.post(() -> {
                if (isFinishing() || isDestroyed()) return;
                renderBottomNav();
                if ("settings".equals(activeTab) && "updates".equals(settingsPage)) {
                    renderActiveTab();
                } else if (manual) {
                    Toast.makeText(this, res.getMessage(), Toast.LENGTH_LONG).show();
                }
            });
        });
    }

    private String formatRelativeTime(long ms) {
        if (ms <= 0L) return "Never";
        long diffMin = Math.max(0L, (System.currentTimeMillis() - ms) / 60_000L);
        if (diffMin < 1L) return "Just now";
        if (diffMin < 60L) return diffMin + "m ago";
        long hours = diffMin / 60L;
        if (hours < 24L) return hours + "h ago";
        return (hours / 24L) + "d ago";
    }

    private void copyAboutText(String clipLabel, String value, String toastMsg) {
        try {
            ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm != null) cm.setPrimaryClip(ClipData.newPlainText(clipLabel, value));
            Toast.makeText(this, toastMsg, Toast.LENGTH_SHORT).show();
        } catch (Throwable ignored) {}
    }

    private LinearLayout buildMetaCell(String caption, String value, View.OnClickListener onClick) {
        LinearLayout cell = new LinearLayout(this);
        cell.setOrientation(LinearLayout.VERTICAL);
        cell.setPadding(dp(10), dp(9), dp(10), dp(9));
        int fill = darkMode ? Color.argb(51, 0, 0, 0) : withAlpha(textPrimary, 10);
        int stroke = darkMode ? Color.argb(26, 255, 255, 255) : dividerColor;
        Drawable bg = roundedBg(fill, 13, stroke, 1);
        cell.setBackground(onClick != null ? pressable(bg) : bg);

        TextView capTv = label(caption.toUpperCase(java.util.Locale.US), 9, true, textSecondary);
        capTv.setLetterSpacing(0.05f);
        capTv.setIncludeFontPadding(false);
        cell.addView(capTv);

        cell.addView(spacer(2));

        TextView valTv = label(value, 12, true, textPrimary);
        valTv.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        valTv.setSingleLine(true);
        valTv.setEllipsize(TextUtils.TruncateAt.END);
        valTv.setFontFeatureSettings("tnum");
        valTv.setIncludeFontPadding(false);
        cell.addView(valTv);

        if (onClick != null) {
            cell.setClickable(true);
            cell.setFocusable(true);
            cell.setOnClickListener(onClick);
        }
        return cell;
    }

    private LinearLayout buildTrustPill(String iconName, String text, int fgColor, int bgColor, int strokeColor) {
        LinearLayout pill = new LinearLayout(this);
        pill.setOrientation(LinearLayout.HORIZONTAL);
        pill.setGravity(Gravity.CENTER_VERTICAL);
        pill.setPadding(dp(9), dp(4), dp(9), dp(4));
        pill.setBackground(roundedBg(bgColor, 999, strokeColor, 1));

        ImageView iv = new ImageView(this);
        iv.setImageDrawable(UiIcons.get(iconName, fgColor));
        LinearLayout.LayoutParams iconLp = new LinearLayout.LayoutParams(dp(11), dp(11));
        iconLp.setMargins(0, 0, dp(5), 0);
        pill.addView(iv, iconLp);

        TextView tv = label(text, 10, true, fgColor);
        tv.setIncludeFontPadding(false);
        pill.addView(tv);
        return pill;
    }

    private void renderUpdatesPage() {
        final String versionDisp = app.tubestream.extension.update.AppUpdateChecker.versionDisplay();
        final String channelLbl = app.tubestream.extension.update.AppUpdateChecker.channelLabel();
        final boolean isDebug = app.tubestream.extension.update.AppUpdateChecker.isDebugBuild();
        final String buildNum = app.tubestream.extension.update.AppUpdateChecker.buildNumberLabel();
        final String shortSha = app.tubestream.extension.update.AppUpdateChecker.shortShaLabel();
        final boolean hasRealSha = app.tubestream.extension.update.AppUpdateChecker.hasRealSha();
        final String fullBuildInfo = app.tubestream.extension.update.AppUpdateChecker.copyableBuildInfo();
        final long lastCheckMs = app.tubestream.extension.update.AppUpdateChecker.getLastCheckMs(this);

        // 1. Hero App Identity Card
        LinearLayout heroCard = new LinearLayout(this);
        heroCard.setOrientation(LinearLayout.VERTICAL);
        heroCard.setPadding(dp(16), dp(18), dp(16), dp(16));
        GradientDrawable heroBg = new GradientDrawable(
            GradientDrawable.Orientation.TL_BR,
            new int[] {
                HostUiBridge.blendTowards(surfaceColor, accentColor, darkMode ? 0.22f : 0.10f),
                surfaceColor
            }
        );
        heroBg.setCornerRadius(dp(24));
        heroBg.setStroke(dp(1), darkMode ? Color.argb(46, 255, 255, 255) : dividerColor);
        heroCard.setBackground(heroBg);

        LinearLayout heroTop = new LinearLayout(this);
        heroTop.setOrientation(LinearLayout.HORIZONTAL);
        heroTop.setGravity(Gravity.CENTER_VERTICAL);

        FrameLayout appMark = new FrameLayout(this);
        GradientDrawable markBg = new GradientDrawable(
            GradientDrawable.Orientation.TL_BR,
            new int[] {
                HostUiBridge.blendTowards(accentColor, Color.WHITE, 0.14f),
                HostUiBridge.blendTowards(accentColor, Color.BLACK, 0.24f)
            }
        );
        markBg.setCornerRadius(dp(17));
        markBg.setStroke(dp(1), Color.argb(72, 255, 255, 255));
        appMark.setBackground(markBg);
        ImageView markIcon = new ImageView(this);
        markIcon.setImageDrawable(UiIcons.get("play", onAccentColor));
        appMark.addView(markIcon, new FrameLayout.LayoutParams(dp(26), dp(26), Gravity.CENTER));
        LinearLayout.LayoutParams markLp = new LinearLayout.LayoutParams(dp(56), dp(56));
        markLp.setMargins(0, 0, dp(14), 0);
        heroTop.addView(appMark, markLp);

        LinearLayout heroMeta = new LinearLayout(this);
        heroMeta.setOrientation(LinearLayout.VERTICAL);
        TextView nameTv = label("TubeStream", 20, true, textPrimary);
        nameTv.setLetterSpacing(-0.025f);
        nameTv.setIncludeFontPadding(false);
        heroMeta.addView(nameTv);

        LinearLayout versionRow = new LinearLayout(this);
        versionRow.setOrientation(LinearLayout.HORIZONTAL);
        versionRow.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams vRowLp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
        );
        vRowLp.topMargin = dp(4);
        TextView verTv = label(versionDisp, 12, true, textSecondary);
        verTv.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        verTv.setFontFeatureSettings("tnum");
        verTv.setIncludeFontPadding(false);
        LinearLayout.LayoutParams verLp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
        );
        verLp.setMargins(0, 0, dp(7), 0);
        versionRow.addView(verTv, verLp);

        int badgeColor = isDebug
            ? Color.parseColor(darkMode ? "#FBBF24" : "#B45309")
            : Color.parseColor(darkMode ? "#34D399" : "#059669");
        int badgeBg = isDebug
            ? Color.argb(darkMode ? 36 : 28, 251, 191, 36)
            : Color.argb(darkMode ? 36 : 28, 52, 211, 153);
        int badgeStroke = isDebug
            ? Color.argb(76, 251, 191, 36)
            : Color.argb(76, 52, 211, 153);
        TextView channelBadge = label(channelLbl, 9, true, badgeColor);
        channelBadge.setLetterSpacing(0.06f);
        channelBadge.setIncludeFontPadding(false);
        channelBadge.setPadding(dp(7), dp(2), dp(7), dp(2));
        channelBadge.setBackground(roundedBg(badgeBg, 999, badgeStroke, 1));
        versionRow.addView(channelBadge);
        heroMeta.addView(versionRow, vRowLp);
        heroTop.addView(heroMeta, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        FrameLayout copyBuildBtn = new FrameLayout(this);
        int copyFill = darkMode ? Color.argb(46, 0, 0, 0) : withAlpha(textPrimary, 12);
        int copyStroke = darkMode ? Color.argb(26, 255, 255, 255) : dividerColor;
        copyBuildBtn.setBackground(pressable(roundedBg(copyFill, 11, copyStroke, 1)));
        copyBuildBtn.setContentDescription("Copy build info");
        ImageView copyIcon = new ImageView(this);
        copyIcon.setImageDrawable(UiIcons.get("copy", textSecondary));
        copyBuildBtn.addView(copyIcon, new FrameLayout.LayoutParams(dp(16), dp(16), Gravity.CENTER));
        copyBuildBtn.setOnClickListener(v -> copyAboutText("TubeStream build info", fullBuildInfo, "Build info copied"));
        heroTop.addView(copyBuildBtn, new LinearLayout.LayoutParams(dp(34), dp(34)));

        heroCard.addView(heroTop);
        heroCard.addView(spacer(15));

        LinearLayout metaGrid = new LinearLayout(this);
        metaGrid.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams cellLp1 = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        cellLp1.setMargins(0, 0, dp(8), 0);
        LinearLayout.LayoutParams cellLp2 = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        cellLp2.setMargins(0, 0, dp(8), 0);
        LinearLayout.LayoutParams cellLp3 = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);

        metaGrid.addView(buildMetaCell("Build", buildNum, null), cellLp1);
        metaGrid.addView(
            buildMetaCell("Commit", shortSha, hasRealSha
                ? v -> copyAboutText("Commit hash", shortSha, "Commit " + shortSha + " copied")
                : null),
            cellLp2
        );
        metaGrid.addView(buildMetaCell("Checked", formatRelativeTime(lastCheckMs), null), cellLp3);
        heroCard.addView(metaGrid);

        LinearLayout.LayoutParams heroCardLp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        );
        heroCardLp.topMargin = dp(4);
        heroCardLp.bottomMargin = dp(14);
        bodyContainer.addView(heroCard, heroCardLp);

        // 2. Update Checker & Auto-Check Card
        final app.tubestream.extension.update.AppUpdateChecker.UpdateInfo info = pendingUpdateInfo;
        final int greenFg = Color.parseColor(darkMode ? "#34D399" : "#059669");
        final int greenBg = Color.argb(darkMode ? 36 : 26, 52, 211, 153);
        final int greenBorder = Color.argb(darkMode ? 76 : 64, 52, 211, 153);
        final int errFg = Color.parseColor(darkMode ? "#FF6B73" : "#DC2626");
        final int errBg = Color.argb(darkMode ? 34 : 24, 255, 91, 99);
        final int errBorder = Color.argb(72, 255, 91, 99);

        LinearLayout updateCard = new LinearLayout(this);
        updateCard.setOrientation(LinearLayout.VERTICAL);
        updateCard.setPadding(dp(16), dp(16), dp(16), dp(16));
        updateCard.setBackground(roundedBg(surfaceColor, 22, darkMode ? Color.argb(26, 255, 255, 255) : dividerColor, 1));

        // Status banner
        int bannerBg = darkMode ? HostUiBridge.blendTowards(surfaceColor, Color.BLACK, 0.14f) : surface2Color;
        int bannerBorder = darkMode ? Color.argb(26, 255, 255, 255) : dividerColor;
        int statusIconBg = darkMode ? Color.argb(22, 255, 255, 255) : withAlpha(textPrimary, 16);
        int statusIconFg = HostUiBridge.blendTowards(accentColor, Color.WHITE, darkMode ? 0.25f : 0f);
        String statusIconName = "refresh";
        String bannerTitle = "Ready to check";
        String bannerSub = "Official GitHub Releases channel";

        if (updateChecking) {
            bannerTitle = "Checking for updates…";
            bannerSub = "Contacting official GitHub Releases";
        } else if (lastUpdateCheckFailed) {
            bannerBg = errBg;
            bannerBorder = errBorder;
            statusIconBg = Color.argb(46, 255, 91, 99);
            statusIconFg = errFg;
            statusIconName = "info";
            bannerTitle = "Could not check updates";
            bannerSub = (updateStatusNote != null && !updateStatusNote.isEmpty())
                ? updateStatusNote : "Check your connection and try again";
        } else if (info != null) {
            bannerBg = withAlpha(accentColor, darkMode ? 36 : 24);
            bannerBorder = withAlpha(accentColor, 82);
            statusIconBg = withAlpha(accentColor, 54);
            statusIconFg = darkMode ? HostUiBridge.blendTowards(accentColor, Color.WHITE, 0.35f) : accentColor;
            statusIconName = "download";
            bannerTitle = "Update available";
            bannerSub = info.getTagName() + " is ready to download & install";
        } else if (lastCheckMs > 0L) {
            bannerBg = greenBg;
            bannerBorder = greenBorder;
            statusIconBg = Color.argb(51, 52, 211, 153);
            statusIconFg = greenFg;
            statusIconName = "check";
            bannerTitle = "You're up to date";
            bannerSub = versionDisp + (isDebug ? "-debug" : "") + " is the latest build";
        }

        LinearLayout statusBanner = new LinearLayout(this);
        statusBanner.setOrientation(LinearLayout.HORIZONTAL);
        statusBanner.setGravity(Gravity.CENTER_VERTICAL);
        statusBanner.setPadding(dp(12), dp(10), dp(12), dp(10));
        statusBanner.setBackground(roundedBg(bannerBg, 14, bannerBorder, 1));

        FrameLayout statusBadge = new FrameLayout(this);
        statusBadge.setBackground(roundedBg(statusIconBg, 999, 0, 0));
        if (updateChecking) {
            ProgressBar spin = new ProgressBar(this, null, android.R.attr.progressBarStyleSmall);
            spin.setIndeterminateTintList(ColorStateList.valueOf(statusIconFg));
            statusBadge.addView(spin, new FrameLayout.LayoutParams(dp(16), dp(16), Gravity.CENTER));
        } else {
            ImageView sIv = new ImageView(this);
            sIv.setImageDrawable(UiIcons.get(statusIconName, statusIconFg));
            statusBadge.addView(sIv, new FrameLayout.LayoutParams(dp(15), dp(15), Gravity.CENTER));
        }
        LinearLayout.LayoutParams badgeLp = new LinearLayout.LayoutParams(dp(28), dp(28));
        badgeLp.setMargins(0, 0, dp(10), 0);
        statusBanner.addView(statusBadge, badgeLp);

        LinearLayout statusCopy = new LinearLayout(this);
        statusCopy.setOrientation(LinearLayout.VERTICAL);
        TextView stTitle = label(bannerTitle, 13, true, textPrimary);
        stTitle.setIncludeFontPadding(false);
        statusCopy.addView(stTitle);
        TextView stSub = label(bannerSub, 11, false, textSecondary);
        stSub.setPadding(0, dp(2), 0, 0);
        stSub.setIncludeFontPadding(false);
        statusCopy.addView(stSub);
        statusBanner.addView(statusCopy, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        updateCard.addView(statusBanner);

        updateCard.addView(spacer(14));

        // Primary gradient pill button
        LinearLayout checkPill = new LinearLayout(this);
        checkPill.setOrientation(LinearLayout.HORIZONTAL);
        checkPill.setGravity(Gravity.CENTER);
        checkPill.setPadding(dp(16), dp(12), dp(16), dp(12));
        GradientDrawable btnGrad = new GradientDrawable(
            GradientDrawable.Orientation.TL_BR,
            new int[] {
                HostUiBridge.blendTowards(accentColor, Color.WHITE, 0.14f),
                accentColor
            }
        );
        btnGrad.setCornerRadius(dp(999));
        checkPill.setBackground(updateChecking ? btnGrad : pressable(btnGrad));
        checkPill.setAlpha(updateChecking ? 0.72f : 1f);
        checkPill.setEnabled(!updateChecking);
        checkPill.setClickable(!updateChecking);
        checkPill.setFocusable(!updateChecking);
        if (updateChecking) {
            ProgressBar btnSpin = new ProgressBar(this, null, android.R.attr.progressBarStyleSmall);
            btnSpin.setIndeterminateTintList(ColorStateList.valueOf(onAccentColor));
            LinearLayout.LayoutParams spLp = new LinearLayout.LayoutParams(dp(15), dp(15));
            spLp.setMargins(0, 0, dp(8), 0);
            checkPill.addView(btnSpin, spLp);
        } else {
            ImageView btnIv = new ImageView(this);
            btnIv.setImageDrawable(UiIcons.get(lastUpdateCheckFailed ? "refresh" : "download", onAccentColor));
            LinearLayout.LayoutParams bIvLp = new LinearLayout.LayoutParams(dp(16), dp(16));
            bIvLp.setMargins(0, 0, dp(8), 0);
            checkPill.addView(btnIv, bIvLp);
        }
        String checkLabel = updateChecking ? "Checking GitHub Releases…"
            : (lastUpdateCheckFailed ? "Retry check" : "Check for updates");
        TextView btnTv = label(checkLabel, 13, true, onAccentColor);
        btnTv.setIncludeFontPadding(false);
        checkPill.addView(btnTv);
        checkPill.setOnClickListener(v -> checkUpdatesNow(true));
        updateCard.addView(checkPill, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(46)));

        updateCard.addView(spacer(14));
        updateCard.addView(divider());
        updateCard.addView(spacer(4));

        updateCard.addView(toggleRow(
            "Auto-check daily",
            "Silently checks GitHub Releases once every 24 hours",
            app.tubestream.extension.update.AppUpdateChecker.isAutoCheckEnabled(this),
            v -> {
                app.tubestream.extension.update.AppUpdateChecker.setAutoCheckEnabled(this, v);
                Toast.makeText(this, v ? "Daily auto-check enabled" : "Daily auto-check paused", Toast.LENGTH_SHORT).show();
            }
        ));

        LinearLayout.LayoutParams updCardLp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        );
        updCardLp.bottomMargin = dp(14);
        bodyContainer.addView(updateCard, updCardLp);

        // 3. Pending Update Card (shown when a newer release is available)
        if (info != null) {
            LinearLayout availCard = new LinearLayout(this);
            availCard.setOrientation(LinearLayout.VERTICAL);
            availCard.setPadding(dp(16), dp(16), dp(16), dp(16));
            availCard.setBackground(roundedBg(surfaceColor, 22, accentColor, 1));
            availCard.addView(label(info.getTitle(), 15, true, textPrimary));
            String meta = info.getTagName()
                + (!info.getPublishedDate().isEmpty() ? " · " + info.getPublishedDate() : "")
                + (!info.formattedSize().isEmpty() ? " · " + info.formattedSize() : "");
            TextView metaTv = label(meta, 11, false, Color.parseColor("#FBBF24"));
            metaTv.setFontFeatureSettings("tnum");
            metaTv.setPadding(0, dp(3), 0, dp(8));
            availCard.addView(metaTv);
            if (!info.getReleaseNotes().isEmpty()) {
                TextView notesTv = label(info.getReleaseNotes(), 12, false, textSecondary);
                notesTv.setPadding(0, 0, 0, dp(12));
                availCard.addView(notesTv);
            }
            Button installBtn = primaryRoundedButton("Download & Install");
            installBtn.setBackground(pressable(roundedBg(accentColor, 999, 0, 0)));
            installBtn.setOnClickListener(v -> showUpdateDownloadDialog(info));
            availCard.addView(installBtn, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(42)));
            availCard.addView(spacer(6));
            Button ignoreBtn = outlineButton("Skip this version");
            ignoreBtn.setBackground(pressable(roundedBg(surface2Color, 999, dividerColor, 1)));
            ignoreBtn.setOnClickListener(v -> {
                app.tubestream.extension.update.AppUpdateChecker.ignoreTag(this, info.getTagName());
                pendingUpdateInfo = null;
                updateStatusNote = "Skipped " + info.getTagName();
                renderBottomNav();
                renderActiveTab();
            });
            availCard.addView(ignoreBtn, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(38)));
            LinearLayout.LayoutParams availLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            );
            availLp.bottomMargin = dp(14);
            bodyContainer.addView(availCard, availLp);
        }

        // 4. Verified Downloads Integrity Card
        LinearLayout safeCard = new LinearLayout(this);
        safeCard.setOrientation(LinearLayout.VERTICAL);
        safeCard.setPadding(dp(16), dp(15), dp(16), dp(15));
        safeCard.setBackground(roundedBg(
            Color.argb(darkMode ? 16 : 20, 52, 211, 153),
            22,
            Color.argb(darkMode ? 52 : 68, 52, 211, 153),
            1
        ));

        LinearLayout safeHead = new LinearLayout(this);
        safeHead.setOrientation(LinearLayout.HORIZONTAL);
        safeHead.setGravity(Gravity.CENTER_VERTICAL);
        FrameLayout shieldBadge = new FrameLayout(this);
        shieldBadge.setBackground(roundedBg(greenBg, 11, greenBorder, 1));
        ImageView shieldIv = new ImageView(this);
        shieldIv.setImageDrawable(UiIcons.get("shield_check", greenFg));
        shieldBadge.addView(shieldIv, new FrameLayout.LayoutParams(dp(17), dp(17), Gravity.CENTER));
        LinearLayout.LayoutParams shieldLp = new LinearLayout.LayoutParams(dp(32), dp(32));
        shieldLp.setMargins(0, 0, dp(10), 0);
        safeHead.addView(shieldBadge, shieldLp);
        safeHead.addView(label("Verified downloads", 13, true, textPrimary));
        safeCard.addView(safeHead);

        safeCard.addView(spacer(10));
        TextView safeCopy = label(
            "Updates download only from official GitHub Releases over HTTPS and are checked against the release SHA-256 file before Android opens the installer.",
            11, false, darkMode ? Color.parseColor("#CFD1E3") : textSecondary
        );
        safeCopy.setLineSpacing(dp(2), 1f);
        safeCard.addView(safeCopy);

        safeCard.addView(spacer(10));
        BadgeWrapLayout trustRow = new BadgeWrapLayout(this, dp(6), dp(6));
        int pillFg = darkMode ? Color.parseColor("#B7F3D9") : Color.parseColor("#047857");
        int pillBg = Color.argb(darkMode ? 30 : 24, 52, 211, 153);
        int pillStroke = Color.argb(darkMode ? 56 : 70, 52, 211, 153);
        trustRow.addView(buildTrustPill("lock", "HTTPS only", pillFg, pillBg, pillStroke));
        trustRow.addView(buildTrustPill("check", "SHA-256 verified", pillFg, pillBg, pillStroke));
        safeCard.addView(trustRow);

        bodyContainer.addView(safeCard);

        // 5. Footer
        TextView sourceFooter = label("Official GitHub Releases • Secure Update Channel", 11, false, textSecondary);
        sourceFooter.setAlpha(0.72f);
        sourceFooter.setGravity(Gravity.CENTER);
        sourceFooter.setPadding(0, dp(14), 0, dp(12));
        bodyContainer.addView(sourceFooter);
    }

    private void showUpdateDownloadDialog(final app.tubestream.extension.update.AppUpdateChecker.UpdateInfo info) {
        final java.util.concurrent.atomic.AtomicBoolean cancelled = new java.util.concurrent.atomic.AtomicBoolean(false);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(20), dp(14), dp(20), dp(10));
        final TextView msg = label("Preparing verified download…", 13, false, textPrimary);
        box.addView(msg);
        box.addView(spacer(10));
        final ProgressBar bar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        bar.setMax(100);
        bar.setProgress(2);
        bar.setProgressTintList(ColorStateList.valueOf(accentColor));
        box.addView(bar, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(8)));

        final AlertDialog dlg = new AlertDialog.Builder(this)
            .setTitle("Updating " + info.getTagName())
            .setView(box)
            .setCancelable(false)
            .setNegativeButton("Cancel", (d, w) -> {
                cancelled.set(true);
                Toast.makeText(this, "Update download cancelled.", Toast.LENGTH_SHORT).show();
            })
            .create();
        dlg.show();

        safeExec(() -> {
            app.tubestream.extension.update.AppUpdateChecker.DownloadResult dl =
                app.tubestream.extension.update.AppUpdateChecker.downloadAndVerify(
                    this, info, (pct, status) -> main.post(() -> {
                        if (isFinishing() || isDestroyed() || cancelled.get()) return;
                        bar.setProgress(pct);
                        msg.setText(status);
                    }), cancelled
                );
            main.post(() -> {
                if (isFinishing() || isDestroyed()) return;
                try { dlg.dismiss(); } catch (Throwable ignored) {}
                if (cancelled.get()) return;
                if (dl.getOk() && dl.getApkFile() != null) {
                    promptOrLaunchUpdateInstaller(dl.getApkFile());
                } else {
                    new AlertDialog.Builder(this)
                        .setTitle("Update failed")
                        .setMessage(dl.getMessage())
                        .setPositiveButton("Retry", (d, w) -> showUpdateDownloadDialog(info))
                        .setNegativeButton("Close", null)
                        .show();
                }
            });
        });
    }

    private void promptOrLaunchUpdateInstaller(final java.io.File apkFile) {
        if (!app.tubestream.extension.update.AppUpdateChecker.canInstallPackages(this)) {
            new AlertDialog.Builder(this)
                .setTitle("Allow app installs")
                .setMessage("Android needs permission to install updates from TubeStream. Enable \"Allow from this source\", then return and tap Install.")
                .setPositiveButton("Open Settings", (d, w) -> {
                    app.tubestream.extension.update.AppUpdateChecker.openInstallPermissionSettings(this);
                    new AlertDialog.Builder(this)
                        .setTitle("Ready to install?")
                        .setMessage("Once enabled in Settings, tap Install to finish updating.")
                        .setPositiveButton("Install", (d2, w2) -> promptOrLaunchUpdateInstaller(apkFile))
                        .setNegativeButton("Later", null)
                        .show();
                })
                .setNegativeButton("Cancel", null)
                .show();
            return;
        }
        boolean launched = app.tubestream.extension.update.AppUpdateChecker.launchInstaller(this, apkFile);
        if (!launched) {
            Toast.makeText(this, "Could not open Android's package installer.", Toast.LENGTH_LONG).show();
        }
    }

    private View settingsNavRow(
        String iconName, String title, String sub, String valueText, TextView customValue, Runnable onClick
    ) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinimumHeight(dp(58));
        row.setPadding(dp(6), dp(10), dp(6), dp(10));
        HostUiBridge.applyBoundedRipple(row);

        ImageView badge = new ImageView(this);
        int iconFg = darkMode
            ? Color.rgb(
                (int) (Color.red(accentColor) * 0.72f + 255 * 0.28f),
                (int) (Color.green(accentColor) * 0.72f + 255 * 0.28f),
                (int) (Color.blue(accentColor) * 0.72f + 255 * 0.28f)
            )
            : accentColor;
        badge.setImageDrawable(UiIcons.get(iconName, iconFg));
        badge.setPadding(dp(9), dp(9), dp(9), dp(9));
        badge.setBackground(roundedBg(
            withAlpha(accentColor, darkMode ? 41 : 26),
            11,
            withAlpha(accentColor, darkMode ? 87 : 62),
            1
        ));
        LinearLayout.LayoutParams bLp = new LinearLayout.LayoutParams(dp(36), dp(36));
        bLp.setMargins(0, 0, dp(12), 0);
        row.addView(badge, bLp);

        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);
        TextView titleTv = label(title, 14, true, textPrimary);
        titleTv.setSingleLine(true);
        titleTv.setEllipsize(TextUtils.TruncateAt.END);
        texts.addView(titleTv);
        TextView subTv = label(sub, 11, false, textSecondary);
        subTv.setSingleLine(true);
        subTv.setEllipsize(TextUtils.TruncateAt.END);
        subTv.setPadding(0, dp(1), 0, 0);
        texts.addView(subTv);
        LinearLayout.LayoutParams textLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        textLp.setMargins(0, 0, dp(8), 0);
        row.addView(texts, textLp);

        TextView valTv = customValue != null ? customValue : (valueText != null ? label(valueText, 11, false, textSecondary) : null);
        if (valTv != null) {
            valTv.setFontFeatureSettings("tnum");
            valTv.setIncludeFontPadding(false);
            valTv.setSingleLine(true);
            valTv.setEllipsize(TextUtils.TruncateAt.END);
            valTv.setMaxWidth(dp(116));
            valTv.setPadding(dp(6), 0, dp(6), 0);
            row.addView(valTv);
        }

        ImageView chev = new ImageView(this);
        chev.setImageDrawable(UiIcons.get("chevron", withAlpha(textSecondary, 150)));
        row.addView(chev, new LinearLayout.LayoutParams(dp(15), dp(15)));

        row.setOnClickListener(v -> onClick.run());
        return row;
    }

    private void renderAppearancePage() {
        final String themeMode = libraryStore.getThemeMode();
        final boolean isLight = "light".equals(themeMode) || (CustomColors.MODE.equals(themeMode) && !darkMode);

        // Top reset pill inside page header strip
        LinearLayout topStrip = new LinearLayout(this);
        topStrip.setOrientation(LinearLayout.HORIZONTAL);
        topStrip.setGravity(Gravity.CENTER_VERTICAL | Gravity.END);
        topStrip.setPadding(0, 0, 0, dp(6));
        TextView topResetBtn = label("Reset", 11, true, textSecondary);
        topResetBtn.setPadding(dp(12), dp(6), dp(12), dp(6));
        topResetBtn.setBackground(roundedBg(surfaceColor, 999, dividerColor, 1));
        topResetBtn.setContentDescription("Reset Navigation Bar");
        topResetBtn.setOnClickListener(v -> showResetNavDialog());
        HostUiBridge.applyBoundedRipple(topResetBtn);
        topStrip.addView(topResetBtn);
        bodyContainer.addView(topStrip);

        // Sticky-style Live Preview Card (Mini Poster Shelf + Live Floating Dock)
        bodyContainer.addView(buildAppearanceLivePreview(themeMode, isLight));

        // 4-tab pill bar: Theme | Type | Glass | Tabs
        LinearLayout tabBar = new LinearLayout(this);
        tabBar.setOrientation(LinearLayout.HORIZONTAL);
        tabBar.setPadding(dp(4), dp(4), dp(4), dp(4));
        tabBar.setBackground(roundedBg(surfaceColor, 14, dividerColor, 1));
        String[][] tabs = {
            {"theme", "Theme"},
            {"type", "Type"},
            {"glass", "Glass"},
            {"layout", "Tabs"}
        };
        for (String[] t : tabs) {
            final String tabId = t[0];
            boolean active = tabId.equals(appearanceTab);
            TextView tv = new TextView(this);
            tv.setText(t[1]);
            tv.setTextSize(12f);
            tv.setTypeface(resolveTypeface(active, false));
            tv.setTextColor(active ? onAccentColor : textSecondary);
            tv.setGravity(Gravity.CENTER);
            tv.setSingleLine(true);
            tv.setIncludeFontPadding(false);
            tv.setPadding(dp(6), dp(8), dp(6), dp(8));
            if (active) {
                tv.setBackground(roundedBg(accentColor, 10, 0, 0));
            } else {
                HostUiBridge.applyBoundedRipple(tv);
            }
            tv.setOnClickListener(v -> {
                if (!tabId.equals(appearanceTab)) {
                    appearanceTab = tabId;
                    renderActiveTab();
                }
            });
            tabBar.addView(tv, new LinearLayout.LayoutParams(0, dp(34), 1f));
        }
        LinearLayout.LayoutParams barLp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        );
        barLp.topMargin = dp(10);
        barLp.bottomMargin = dp(12);
        bodyContainer.addView(tabBar, barLp);

        if ("type".equals(appearanceTab)) {
            renderAppearanceTypeTab();
        } else if ("glass".equals(appearanceTab)) {
            renderAppearanceGlassTab();
        } else if ("layout".equals(appearanceTab)) {
            renderAppearanceTabsTab();
        } else {
            renderAppearanceThemeTab(themeMode);
        }
    }

    private View buildAppearanceLivePreview(String themeMode, boolean isLight) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setClipChildren(true);
        card.setClipToPadding(true);
        int wpStart = isLight ? Color.parseColor("#CFD9C2") : CustomColors.mix(bgColor, accentColor, 0.28f);
        int wpEnd = isLight ? Color.parseColor("#F2F5EE") : CustomColors.mix(bgColor, Color.BLACK, 0.25f);
        android.graphics.drawable.GradientDrawable bgGrad = new android.graphics.drawable.GradientDrawable(
            android.graphics.drawable.GradientDrawable.Orientation.TL_BR,
            new int[]{wpStart, wpEnd}
        );
        bgGrad.setCornerRadius(dp(20));
        bgGrad.setStroke(dp(1), dividerColor);
        card.setBackground(bgGrad);
        card.setPadding(dp(10), dp(8), dp(10), dp(10));

        // Toolbar row: LIVE PREVIEW badge + Simulate scroll + Hide/Show
        LinearLayout toolbar = new LinearLayout(this);
        toolbar.setOrientation(LinearLayout.HORIZONTAL);
        toolbar.setGravity(Gravity.CENTER_VERTICAL);

        LinearLayout badge = new LinearLayout(this);
        badge.setOrientation(LinearLayout.HORIZONTAL);
        badge.setGravity(Gravity.CENTER_VERTICAL);
        badge.setPadding(dp(8), dp(3), dp(8), dp(3));
        badge.setBackground(roundedBg(Color.argb(135, 15, 18, 13), 999, Color.argb(35, 255, 255, 255), 1));
        View dot = new View(this);
        dot.setBackground(roundedBg(accentColor, 999, 0, 0));
        LinearLayout.LayoutParams dotLp = new LinearLayout.LayoutParams(dp(5), dp(5));
        dotLp.setMarginEnd(dp(5));
        badge.addView(dot, dotLp);
        TextView badgeTv = label("LIVE PREVIEW", 10, true, Color.parseColor("#EEF2E9"));
        badgeTv.setTag("skip_custom_font");
        badgeTv.setLetterSpacing(0.04f);
        badge.addView(badgeTv);
        toolbar.addView(badge);

        toolbar.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1f));

        TextView simBtn = label("Simulate scroll", 10, true, Color.parseColor("#EEF2E9"));
        simBtn.setTag("skip_custom_font");
        simBtn.setPadding(dp(8), dp(4), dp(8), dp(4));
        simBtn.setBackground(roundedBg(Color.argb(130, 15, 18, 13), 999, Color.argb(38, 255, 255, 255), 1));
        simBtn.setOnClickListener(v -> {
            if (!libraryStore.getNavAutoHideScroll()) {
                Toast.makeText(this, "Auto-hide on scroll is OFF", Toast.LENGTH_SHORT).show();
                return;
            }
            previewDockScrollHidden = true;
            renderActiveTab();
            main.postDelayed(() -> {
                previewDockScrollHidden = false;
                if ("appearance".equals(settingsPage)) renderActiveTab();
            }, 1400);
        });
        LinearLayout.LayoutParams simLp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
        );
        simLp.setMarginEnd(dp(5));
        toolbar.addView(simBtn, simLp);

        TextView toggleBtn = label(showAppearancePreview ? "Hide" : "Show", 10, true, Color.parseColor("#EEF2E9"));
        toggleBtn.setTag("skip_custom_font");
        toggleBtn.setPadding(dp(8), dp(4), dp(8), dp(4));
        toggleBtn.setBackground(roundedBg(Color.argb(130, 15, 18, 13), 999, Color.argb(38, 255, 255, 255), 1));
        toggleBtn.setOnClickListener(v -> {
            showAppearancePreview = !showAppearancePreview;
            renderActiveTab();
        });
        toolbar.addView(toggleBtn);
        card.addView(toolbar);

        if (showAppearancePreview) {
            // Mini poster shelf (3 for standard, 4 for compact)
            boolean isCompact = libraryStore.getCompactPosters();
            int count = isCompact ? 4 : 3;
            String[] titles = {"Solstice Drift", "Glass Harbor", "Amber Station", "Night Signal"};
            String[] years = {"2026", "2025", "2026", "2024"};
            int[][] palettes = {
                {Color.parseColor("#E07A5F"), Color.parseColor("#221417")},
                {Color.parseColor("#4B8F8C"), Color.parseColor("#101D24")},
                {Color.parseColor("#C9A24B"), Color.parseColor("#1F190E")},
                {Color.parseColor("#6B7FD7"), Color.parseColor("#13162B")}
            };
            boolean showTitles = libraryStore.getShowPosterTitles();
            boolean showYear = libraryStore.getShowPosterYear();

            LinearLayout shelf = new LinearLayout(this);
            shelf.setOrientation(LinearLayout.HORIZONTAL);
            LinearLayout.LayoutParams shelfLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            );
            shelfLp.topMargin = dp(8);
            shelfLp.bottomMargin = dp(10);

            for (int i = 0; i < count; i++) {
                LinearLayout item = new LinearLayout(this);
                item.setOrientation(LinearLayout.VERTICAL);
                FrameLayout art = new FrameLayout(this);
                android.graphics.drawable.GradientDrawable pg = new android.graphics.drawable.GradientDrawable(
                    android.graphics.drawable.GradientDrawable.Orientation.TL_BR, palettes[i]
                );
                pg.setCornerRadius(dp(8));
                pg.setStroke(dp(1), Color.argb(40, 255, 255, 255));
                art.setBackground(pg);
                View motif = new View(this);
                int motifRadius = i == 1 ? 4 : 999;
                motif.setBackground(roundedBg(Color.argb(56, 255, 255, 255), motifRadius,
                    Color.argb(110, 255, 255, 255), 1));
                if (i == 1) motif.setRotation(45f);
                int mw = i == 2 ? dp(28) : (i == 1 ? dp(18) : dp(22));
                int mh = i == 2 ? dp(10) : (i == 1 ? dp(18) : dp(22));
                art.addView(motif, new FrameLayout.LayoutParams(mw, mh, Gravity.CENTER));
                item.addView(art, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(72)));

                if (showTitles) {
                    TextView tt = label(titles[i], 9, true, isLight ? Color.parseColor("#191D16") : textPrimary);
                    tt.setSingleLine(true);
                    tt.setPadding(dp(1), dp(3), dp(1), 0);
                    item.addView(tt);
                }
                if (showYear) {
                    TextView yy = label(years[i], 8, false, isLight ? Color.parseColor("#3B4235") : textSecondary);
                    yy.setPadding(dp(1), 0, dp(1), 0);
                    item.addView(yy);
                }
                LinearLayout.LayoutParams itemLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
                if (i < count - 1) itemLp.setMarginEnd(dp(6));
                shelf.addView(item, itemLp);
            }
            card.addView(shelf, shelfLp);
        } else {
            card.addView(spacer(10));
        }

        // Live floating navigation dock preview
        LinearLayout dockRow = new LinearLayout(this);
        dockRow.setOrientation(LinearLayout.HORIZONTAL);
        dockRow.setGravity(Gravity.CENTER);
        dockRow.setAlpha(previewDockScrollHidden ? 0.12f : 1f);
        dockRow.setTranslationY(previewDockScrollHidden ? dp(10) : 0);

        boolean translucent = libraryStore.getNavTranslucent();
        String opacityMode = libraryStore.getNavOpacity();
        String tintMode = libraryStore.getNavTintMode();
        String pillStyle = libraryStore.getNavPillStyle();
        String labelMode = libraryStore.getNavLabelMode();
        boolean narrow = libraryStore.getNavNarrow();
        boolean glow = libraryStore.getNavGlow();
        int alpha = "subtle".equals(opacityMode) ? 62 : ("solid".equals(opacityMode) ? 200 : 118);
        int dockBgColor = !translucent
            ? (isLight ? Color.WHITE : Color.parseColor("#1F231B"))
            : ("dark".equals(tintMode)
                ? Color.argb(Math.min(240, alpha + 35), 14, 16, 13)
                : (isLight ? Color.argb(Math.min(235, alpha + 40), 255, 255, 255)
                    : Color.argb(Math.round(alpha * 0.48f), 235, 240, 230)));
        int dockStrokeColor = glow ? Color.argb(120, Color.red(accentColor), Color.green(accentColor), Color.blue(accentColor))
            : Color.argb(isLight ? 36 : 55, isLight ? 25 : 255, isLight ? 29 : 255, isLight ? 22 : 255);
        int dockIconFg = !translucent
            ? (isLight ? Color.parseColor("#20251B") : Color.parseColor("#E8ECE3"))
            : ("dark".equals(tintMode) ? Color.parseColor("#F0F3EC") : (isLight ? Color.parseColor("#1B2016") : Color.parseColor("#F3F6EF")));

        String glossMode = libraryStore.getNavGloss();
        int glossAlpha = !translucent ? 0 : ("off".equals(glossMode) ? 0 : ("soft".equals(glossMode) ? 42 : 78));
        android.graphics.drawable.Drawable dockBgDrawable;
        if (glossAlpha > 0) {
            android.graphics.drawable.GradientDrawable glossOverlay = new android.graphics.drawable.GradientDrawable(
                android.graphics.drawable.GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{Color.argb(glossAlpha, 255, 255, 255), Color.argb(6, 255, 255, 255), Color.argb(Math.max(8, glossAlpha / 4), 255, 255, 255)}
            );
            glossOverlay.setCornerRadius(dp(999));
            dockBgDrawable = new android.graphics.drawable.LayerDrawable(new android.graphics.drawable.Drawable[]{
                roundedBg(dockBgColor, 999, dockStrokeColor, 1),
                glossOverlay
            });
        } else {
            dockBgDrawable = roundedBg(dockBgColor, 999, dockStrokeColor, 1);
        }

        LinearLayout dockPill = new LinearLayout(this);
        dockPill.setOrientation(LinearLayout.HORIZONTAL);
        dockPill.setGravity(Gravity.CENTER_VERTICAL);
        dockPill.setPadding(dp(narrow ? 4 : 5), dp(narrow ? 3 : 4), dp(narrow ? 4 : 5), dp(narrow ? 3 : 4));
        dockPill.setBackground(dockBgDrawable);

        String[][] dockTabs = {
            {"home", "Home", "home", "home_fill"},
            {"library", "Library", "bookmark", "bookmark_fill"},
            {"telegram", "Telegram", "cloud", "cloud_fill"},
            {"settings", "Settings", "settings", "settings_fill"}
        };
        for (String[] dt : dockTabs) {
            final String id = dt[0];
            if ("library".equals(id) && libraryStore.getNavHideLibrary()) continue;
            if ("telegram".equals(id) && libraryStore.getNavHideTelegram()) continue;
            boolean active = id.equals(previewDockTab);
            boolean showLbl = "show".equals(labelMode) || ("active".equals(labelMode) && active);
            int fg = active
                ? ("accent".equals(pillStyle) ? onAccentColor : (isLight && !"dark".equals(tintMode) && translucent ? Color.parseColor("#161A12") : Color.WHITE))
                : dockIconFg;
            LinearLayout tabBtn = new LinearLayout(this);
            tabBtn.setOrientation(LinearLayout.HORIZONTAL);
            tabBtn.setGravity(Gravity.CENTER);
            tabBtn.setPadding(dp(narrow ? 8 : 11), dp(narrow ? 5 : 7), dp(narrow ? 8 : 11), dp(narrow ? 5 : 7));
            if (active) {
                int pBg = "accent".equals(pillStyle) ? accentColor : Color.argb(56, 255, 255, 255);
                int pStroke = (glow && "glass".equals(pillStyle))
                    ? Color.argb(120, Color.red(accentColor), Color.green(accentColor), Color.blue(accentColor))
                    : (active && "glass".equals(pillStyle) ? Color.argb(90, 255, 255, 255) : 0);
                tabBtn.setBackground(roundedBg(pBg, 999, pStroke, pStroke != 0 ? 1 : 0));
            }
            ImageView ic = new ImageView(this);
            ic.setImageDrawable(UiIcons.get(active ? dt[3] : dt[2], fg));
            int icSz = dp(narrow ? 14 : 15);
            tabBtn.addView(ic, new LinearLayout.LayoutParams(icSz, icSz));
            if (showLbl) {
                TextView tv = label(dt[1], narrow ? 9 : 10, active, fg);
                tv.setSingleLine(true);
                LinearLayout.LayoutParams tLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
                );
                tLp.setMarginStart(dp(4));
                tabBtn.addView(tv, tLp);
            }
            tabBtn.setOnClickListener(v -> {
                previewDockTab = id;
                renderActiveTab();
            });
            dockPill.addView(tabBtn);
        }
        dockRow.addView(dockPill);

        if (!libraryStore.getNavHideSearch()) {
            FrameLayout searchFab = new FrameLayout(this);
            if (glossAlpha > 0) {
                android.graphics.drawable.GradientDrawable fabGloss = new android.graphics.drawable.GradientDrawable(
                    android.graphics.drawable.GradientDrawable.Orientation.TOP_BOTTOM,
                    new int[]{Color.argb(glossAlpha, 255, 255, 255), Color.TRANSPARENT}
                );
                fabGloss.setCornerRadius(dp(999));
                searchFab.setBackground(new android.graphics.drawable.LayerDrawable(new android.graphics.drawable.Drawable[]{
                    roundedBg(dockBgColor, 999, dockStrokeColor, 1),
                    fabGloss
                }));
            } else {
                searchFab.setBackground(roundedBg(dockBgColor, 999, dockStrokeColor, 1));
            }
            ImageView sIc = new ImageView(this);
            sIc.setImageDrawable(UiIcons.get("search", dockIconFg));
            int sIcSz = dp(narrow ? 14 : 15);
            searchFab.addView(sIc, new FrameLayout.LayoutParams(sIcSz, sIcSz, Gravity.CENTER));
            searchFab.setContentDescription("Search preview");
            searchFab.setOnClickListener(v ->
                Toast.makeText(this, "Search preview tapped", Toast.LENGTH_SHORT).show());
            int fabSz = dp(narrow ? 30 : 36);
            LinearLayout.LayoutParams fabLp = new LinearLayout.LayoutParams(fabSz, fabSz);
            fabLp.setMarginStart(dp(8));
            dockRow.addView(searchFab, fabLp);
        }
        card.addView(dockRow);
        return card;
    }

    private void renderAppearanceThemeTab(String themeMode) {
        LinearLayout appCard = settingsCard();
        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        TextView kicker = label("COLOUR THEME", 11, true, textSecondary);
        kicker.setLetterSpacing(0.06f);
        head.addView(kicker, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView pill = label(themeDisplayName(themeMode), 10, true, accentColor);
        pill.setPadding(dp(8), dp(2), dp(8), dp(2));
        pill.setBackground(roundedBg(Color.argb(38, Color.red(accentColor), Color.green(accentColor), Color.blue(accentColor)), 999, 0, 0));
        head.addView(pill);
        appCard.addView(head);
        appCard.addView(spacer(10));

        // 3x2 Visual Theme Swatch Grid
        String[][] swatches = {
            {"auto", "Auto", "#243832", "#DCE6E0", "#6C9684"},
            {"dark", "Dark", "#1B1B1F", "#1B1B1F", "#5E84D6"},
            {"amoled", "AMOLED", "#000000", "#000000", "#7CA34A"},
            {"light", "Light", "#F4F5F0", "#F4F5F0", "#5B7E30"},
            {"material", "Material", "#1D211A", "#2F3B24", "#749B42"},
            {"custom", "Custom", "#749B42", "#4A90E2", "#FFFFFF"}
        };
        for (int rowIdx = 0; rowIdx < 2; rowIdx++) {
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            for (int col = 0; col < 3; col++) {
                String[] sw = swatches[rowIdx * 3 + col];
                final String val = sw[0];
                boolean active = val.equals(themeMode);
                LinearLayout tile = new LinearLayout(this);
                tile.setOrientation(LinearLayout.VERTICAL);
                tile.setGravity(Gravity.CENTER_HORIZONTAL);
                tile.setPadding(dp(7), dp(7), dp(7), dp(7));
                tile.setBackground(roundedBg(
                    active ? Color.argb(38, Color.red(accentColor), Color.green(accentColor), Color.blue(accentColor)) : surface2Color,
                    14,
                    active ? accentColor : dividerColor,
                    active ? 2 : 1
                ));
                FrameLayout chip = new FrameLayout(this);
                int[] swatchColors;
                if ("custom".equals(val)) {
                    swatchColors = new int[]{
                        Color.parseColor("#749B42"),
                        Color.parseColor("#4A90E2"),
                        Color.parseColor("#D96B6B"),
                        Color.parseColor("#D9A441")
                    };
                } else if ("auto".equals(val)) {
                    swatchColors = new int[]{
                        Color.parseColor("#243832"),
                        Color.parseColor("#243832"),
                        Color.parseColor("#DCE6E0"),
                        Color.parseColor("#DCE6E0")
                    };
                } else {
                    swatchColors = new int[]{Color.parseColor(sw[2]), Color.parseColor(sw[3])};
                }
                android.graphics.drawable.GradientDrawable g = new android.graphics.drawable.GradientDrawable(
                    android.graphics.drawable.GradientDrawable.Orientation.TL_BR,
                    swatchColors
                );
                g.setCornerRadius(dp(8));
                g.setStroke(dp(1), "light".equals(val) ? Color.argb(38, 0, 0, 0) : Color.argb(40, 255, 255, 255));
                chip.setBackground(g);
                View sDot = new View(this);
                sDot.setBackground(roundedBg(Color.parseColor(sw[4]), 999, Color.argb(120, 255, 255, 255), 1));
                FrameLayout.LayoutParams sDotLp = new FrameLayout.LayoutParams(dp(10), dp(10), Gravity.BOTTOM | Gravity.END);
                sDotLp.setMargins(0, 0, dp(4), dp(4));
                chip.addView(sDot, sDotLp);
                tile.addView(chip, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(28)));
                TextView name = label(sw[1], 11, true, textPrimary);
                name.setPadding(0, dp(5), 0, 0);
                tile.addView(name);
                tile.setOnClickListener(v -> {
                    if (!val.equals(libraryStore.getThemeMode())) {
                        libraryStore.setThemeMode(val);
                        applyTheme();
                    }
                });
                LinearLayout.LayoutParams tLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
                if (col < 2) tLp.setMarginEnd(dp(7));
                row.addView(tile, tLp);
            }
            LinearLayout.LayoutParams rLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            );
            if (rowIdx == 0) rLp.bottomMargin = dp(7);
            appCard.addView(row, rLp);
        }

        if (CustomColors.MODE.equals(themeMode)) appCard.addView(customColorEditor());
        appCard.addView(spacer(6));
        String desc;
        if (CustomColors.MODE.equals(themeMode)) {
            desc = "Pick your own signature accent colour across controls, pills, and glow.";
        } else if ("material".equals(themeMode)) {
            desc = "Material You colours from your wallpaper (Android 12+), following Dark/Light mode.";
        } else if ("dark".equals(themeMode)) {
            desc = "Balanced low-glare charcoal surface with crisp cool-blue accents.";
        } else if ("amoled".equals(themeMode)) {
            desc = "True #000000 black background engineered for OLED battery savings.";
        } else if ("light".equals(themeMode)) {
            desc = "High-legibility soft sage daylight theme for bright environments.";
        } else {
            desc = "Follows your device's system Dark or Light schedule automatically (currently: " + (darkMode ? "Dark" : "Light") + ").";
        }
        appCard.addView(label(desc, 11, false, textSecondary));
        bodyContainer.addView(appCard);
        bodyContainer.addView(spacer(10));

        LinearLayout shelfCard = settingsCard();
        TextView shelfKicker = label("POSTER SHELF", 11, true, textSecondary);
        shelfKicker.setLetterSpacing(0.06f);
        shelfCard.addView(shelfKicker);
        shelfCard.addView(spacer(8));
        String curWidthPreset = libraryStore.getPosterWidthPreset();
        boolean isCompact = "compact".equals(curWidthPreset) || "dense".equals(curWidthPreset);
        LinearLayout psHead = new LinearLayout(this);
        psHead.setOrientation(LinearLayout.HORIZONTAL);
        psHead.addView(label("Poster size", 13, true, textPrimary),
            new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        psHead.addView(label(isCompact ? "4 per row" : "3 per row", 11, false, textSecondary));
        shelfCard.addView(psHead);
        shelfCard.addView(spacer(6));
        shelfCard.addView(segmentedRow(
            new String[][]{{"standard", "Standard"}, {"compact", "Compact"}},
            isCompact ? "compact" : "standard",
            val -> {
                libraryStore.setCompactPosters("compact".equals(val));
                renderActiveTab();
            }
        ));
        shelfCard.addView(spacer(8));
        shelfCard.addView(divider());
        shelfCard.addView(toggleRow("Show poster titles", "Display title text under each poster",
            libraryStore.getShowPosterTitles(), v -> {
                libraryStore.setShowPosterTitles(v);
                libraryStore.setHidePosterLabels(!v);
                renderActiveTab();
            }));
        shelfCard.addView(divider());
        shelfCard.addView(toggleRow("Show poster year", "Display release year under each poster",
            libraryStore.getShowPosterYear(), v -> {
                libraryStore.setShowPosterYear(v);
                renderActiveTab();
            }));
        shelfCard.addView(divider());
        shelfCard.addView(toggleRow("Opening animation", "Plays when the app starts from closed; tap to skip it",
            libraryStore.getOpeningAnimation(), v -> {
                libraryStore.setOpeningAnimation(v);
                matchSplashToTheme();
            }));
        bodyContainer.addView(shelfCard);
    }

    private void renderAppearanceTypeTab() {
        LinearLayout famCard = settingsCard();
        LinearLayout fHead = new LinearLayout(this);
        fHead.setOrientation(LinearLayout.HORIZONTAL);
        fHead.setGravity(Gravity.CENTER_VERTICAL);
        TextView fKicker = label("FONT FAMILY", 11, true, textSecondary);
        fKicker.setLetterSpacing(0.06f);
        fHead.addView(fKicker, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView resetType = label("Reset", 11, true, accentColor);
        resetType.setOnClickListener(v -> {
            libraryStore.setFontFamily("system");
            libraryStore.setFontName("");
            libraryStore.setFontScale(100);
            libraryStore.setFontWeight(500);
            refreshTypography();
            Toast.makeText(this, "Typography reset to defaults", Toast.LENGTH_SHORT).show();
        });
        fHead.addView(resetType);
        famCard.addView(fHead);
        famCard.addView(spacer(10));

        String curFam = libraryStore.getFontFamily();
        String[][] families = {
            {"system", "System", "Aa"},
            {"geometric", "Geometric", "Aa"},
            {"rounded", "Rounded", "Aa"},
            {"serif", "Editorial", "Aa"},
            {"netflix", "Netflix", "Aa"},
            {"custom", "Custom", "+"}
        };
        for (int rowIdx = 0; rowIdx < 2; rowIdx++) {
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            for (int col = 0; col < 3; col++) {
                String[] f = families[rowIdx * 3 + col];
                final String fid = f[0];
                boolean active = fid.equals(curFam);
                LinearLayout tile = new LinearLayout(this);
                tile.setOrientation(LinearLayout.VERTICAL);
                tile.setGravity(Gravity.CENTER_HORIZONTAL);
                tile.setPadding(dp(6), dp(9), dp(6), dp(8));
                tile.setBackground(roundedBg(
                    active ? Color.argb(38, Color.red(accentColor), Color.green(accentColor), Color.blue(accentColor)) : surface2Color,
                    13,
                    active ? accentColor : dividerColor,
                    active ? 2 : 1
                ));
                TextView glyph = new TextView(this);
                glyph.setTag("skip_custom_font");
                glyph.setText(f[2]);
                glyph.setTextSize(17f);
                glyph.setTextColor(textPrimary);
                if ("serif".equals(fid)) glyph.setTypeface(Typeface.SERIF);
                else if ("rounded".equals(fid)) glyph.setTypeface(Typeface.create("sans-serif-rounded", Typeface.NORMAL));
                else if ("geometric".equals(fid)) glyph.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
                else if ("netflix".equals(fid)) {
                    Typeface emb = resolveEmbeddedBaseTypeface();
                    glyph.setTypeface(emb != null ? Typeface.create(emb, Typeface.BOLD) : Typeface.DEFAULT_BOLD);
                } else glyph.setTypeface(Typeface.DEFAULT);
                tile.addView(glyph);
                TextView fName = label(f[1], 10, true, active ? textPrimary : textSecondary);
                fName.setPadding(0, dp(2), 0, 0);
                tile.addView(fName);
                tile.setOnClickListener(v -> {
                    libraryStore.setFontFamily(fid);
                    if ("netflix".equals(fid)) libraryStore.setFontStyle("embedded");
                    else if ("geometric".equals(fid)) libraryStore.setFontStyle("geometric");
                    else if ("system".equals(fid)) libraryStore.setFontStyle("system");
                    refreshTypography();
                });
                LinearLayout.LayoutParams tLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
                if (col < 2) tLp.setMarginEnd(dp(7));
                row.addView(tile, tLp);
            }
            LinearLayout.LayoutParams rLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            );
            if (rowIdx == 0) rLp.bottomMargin = dp(7);
            famCard.addView(row, rLp);
        }

        // Embedded font support (preserved from existing app)
        famCard.addView(spacer(10));
        famCard.addView(divider());
        famCard.addView(spacer(10));
        famCard.addView(label("Font engine", 12, true, textPrimary));
        famCard.addView(spacer(6));
        famCard.addView(segmentedRow(
            new String[][]{
                {"embedded", "Embedded"},
                {"geometric", "Geometric"},
                {"system", "System"}
            },
            libraryStore.getFontStyle(),
            val -> {
                if (!val.equals(libraryStore.getFontStyle())) {
                    libraryStore.setFontStyle(val);
                    refreshTypography();
                }
            }
        ));
        famCard.addView(spacer(10));
        famCard.addView(label("Apply to", 12, true, textPrimary));
        famCard.addView(spacer(6));
        famCard.addView(segmentedRow(
            new String[][]{
                {"app", "Whole app"},
                {"titles", "Titles & cards"}
            },
            libraryStore.getFontScope(),
            val -> {
                if (!val.equals(libraryStore.getFontScope())) {
                    libraryStore.setFontScope(val);
                    refreshTypography();
                }
            }
        ));
        famCard.addView(spacer(8));
        Typeface detectedTf = resolveEmbeddedBaseTypeface();
        String fontNote = (detectedTf != null && !embeddedFontFileName.isEmpty())
            ? "Active GitHub font: " + embeddedFontFileName + " · Applied automatically on launch."
            : "Using geometric sans fallback until you upload a .otf or .ttf into app/src/main/assets/fonts/ on GitHub.";
        famCard.addView(label(fontNote, 11, false, textSecondary));

        if ("netflix".equals(curFam) && detectedTf == null) {
            famCard.addView(spacer(6));
            TextView nfHint = label("Netflix Sans isn't pre-installed here, so it falls back to system sans. Upload a .otf/.ttf into app/src/main/assets/fonts/ or pick a Custom font below.", 11, false, textSecondary);
            nfHint.setPadding(dp(10), dp(7), dp(10), dp(7));
            nfHint.setBackground(roundedBg(surface2Color, 9, dividerColor, 1));
            famCard.addView(nfHint);
        }

        if ("custom".equals(curFam)) {
            famCard.addView(spacer(10));
            famCard.addView(divider());
            famCard.addView(spacer(8));
            famCard.addView(label("Enter a system font name (e.g. serif, sans-serif-condensed, monospace)", 11, false, textSecondary));
            famCard.addView(spacer(6));
            String savedFontName = libraryStore.getFontName();
            String displayFontName = savedFontName.startsWith("system:") ? savedFontName.substring(7) : savedFontName;
            LinearLayout cRow = new LinearLayout(this);
            cRow.setOrientation(LinearLayout.HORIZONTAL);
            cRow.setGravity(Gravity.CENTER_VERTICAL);
            EditText customInput = cloudStreamField("e.g. Georgia, Verdana", displayFontName);
            cRow.addView(customInput, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            TextView applyFontBtn = label("Apply", 11, true, textPrimary);
            applyFontBtn.setPadding(dp(12), dp(8), dp(12), dp(8));
            applyFontBtn.setBackground(roundedBg(surface2Color, 10, dividerColor, 1));
            applyFontBtn.setOnClickListener(v -> {
                String n = customInput.getText().toString().trim();
                if (!n.isEmpty()) {
                    libraryStore.setFontName(n.startsWith("system:") ? n : "system:" + n);
                    libraryStore.setFontFamily("custom");
                    refreshTypography();
                    Toast.makeText(this, "Applied custom font \"" + n + "\"", Toast.LENGTH_SHORT).show();
                }
            });
            LinearLayout.LayoutParams abLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
            );
            abLp.setMarginStart(dp(8));
            cRow.addView(applyFontBtn, abLp);
            famCard.addView(cRow);
            if (!displayFontName.isEmpty()) {
                famCard.addView(spacer(8));
                LinearLayout badgeRow = new LinearLayout(this);
                badgeRow.setOrientation(LinearLayout.HORIZONTAL);
                badgeRow.setGravity(Gravity.CENTER_VERTICAL);
                badgeRow.setPadding(dp(10), dp(6), dp(10), dp(6));
                badgeRow.setBackground(roundedBg(Color.argb(30, Color.red(accentColor), Color.green(accentColor), Color.blue(accentColor)), 8, 0, 0));
                badgeRow.addView(label("Font: " + displayFontName, 11, false, accentColor),
                    new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
                TextView removeFontBtn = label("Remove", 11, true, accentColor);
                removeFontBtn.setOnClickListener(v -> {
                    libraryStore.setFontName("");
                    libraryStore.setFontFamily("system");
                    refreshTypography();
                });
                badgeRow.addView(removeFontBtn);
                famCard.addView(badgeRow);
            }
        }
        bodyContainer.addView(famCard);
        bodyContainer.addView(spacer(10));

        // Size & Thickness card
        LinearLayout sizeCard = settingsCard();
        TextView sKicker = label("SIZE & THICKNESS", 11, true, textSecondary);
        sKicker.setLetterSpacing(0.06f);
        sizeCard.addView(sKicker);
        sizeCard.addView(spacer(8));

        final int curScale = Math.max(85, Math.min(125, libraryStore.getFontScale()));
        LinearLayout szHead = new LinearLayout(this);
        szHead.setOrientation(LinearLayout.HORIZONTAL);
        szHead.addView(label("Font size", 13, true, textPrimary),
            new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        final TextView szBadge = label(curScale + "%", 11, true, accentColor);
        szBadge.setPadding(dp(7), dp(2), dp(7), dp(2));
        szBadge.setBackground(roundedBg(Color.argb(38, Color.red(accentColor), Color.green(accentColor), Color.blue(accentColor)), 7, 0, 0));
        szHead.addView(szBadge);
        sizeCard.addView(szHead);
        android.widget.SeekBar szBar = new android.widget.SeekBar(this);
        szBar.setMax(8);
        szBar.setProgress(Math.round((curScale - 85) / 5f));
        szBar.setOnSeekBarChangeListener(new android.widget.SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(android.widget.SeekBar sb, int p, boolean fromUser) {
                int val = 85 + p * 5;
                szBadge.setText(val + "%");
                if (fromUser) libraryStore.setFontScale(val);
            }
            @Override public void onStartTrackingTouch(android.widget.SeekBar sb) {}
            @Override public void onStopTrackingTouch(android.widget.SeekBar sb) { refreshTypography(); }
        });
        sizeCard.addView(szBar);

        sizeCard.addView(spacer(8));
        sizeCard.addView(divider());
        sizeCard.addView(spacer(8));

        final int curWeight = Math.max(300, Math.min(700, libraryStore.getFontWeight()));
        LinearLayout wtHead = new LinearLayout(this);
        wtHead.setOrientation(LinearLayout.HORIZONTAL);
        wtHead.addView(label("Font thickness", 13, true, textPrimary),
            new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        final TextView wtBadge = label(fontWeightName(curWeight) + " (" + curWeight + ")", 11, true, accentColor);
        wtBadge.setPadding(dp(7), dp(2), dp(7), dp(2));
        wtBadge.setBackground(roundedBg(Color.argb(38, Color.red(accentColor), Color.green(accentColor), Color.blue(accentColor)), 7, 0, 0));
        wtHead.addView(wtBadge);
        sizeCard.addView(wtHead);
        android.widget.SeekBar wtBar = new android.widget.SeekBar(this);
        wtBar.setMax(4);
        wtBar.setProgress(Math.round((curWeight - 300) / 100f));
        wtBar.setOnSeekBarChangeListener(new android.widget.SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(android.widget.SeekBar sb, int p, boolean fromUser) {
                int val = 300 + p * 100;
                wtBadge.setText(fontWeightName(val) + " (" + val + ")");
                if (fromUser) libraryStore.setFontWeight(val);
            }
            @Override public void onStartTrackingTouch(android.widget.SeekBar sb) {}
            @Override public void onStopTrackingTouch(android.widget.SeekBar sb) { refreshTypography(); }
        });
        sizeCard.addView(wtBar);
        sizeCard.addView(spacer(6));
        sizeCard.addView(segmentedRow(
            new String[][]{{"400", "Regular"}, {"500", "Medium"}, {"700", "Bold"}},
            String.valueOf(curWeight),
            val -> {
                libraryStore.setFontWeight(Integer.parseInt(val));
                refreshTypography();
            }
        ));
        bodyContainer.addView(sizeCard);
        bodyContainer.addView(spacer(10));

        // Live Specimen card
        LinearLayout specCard = settingsCard();
        LinearLayout spHead = new LinearLayout(this);
        spHead.setOrientation(LinearLayout.HORIZONTAL);
        spHead.setGravity(Gravity.CENTER_VERTICAL);
        TextView spKicker = label("LIVE SPECIMEN", 11, true, textSecondary);
        spKicker.setLetterSpacing(0.06f);
        spHead.addView(spKicker, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView spPill = label(curFam.substring(0, 1).toUpperCase(java.util.Locale.US) + curFam.substring(1), 10, true, accentColor);
        spPill.setPadding(dp(8), dp(2), dp(8), dp(2));
        spPill.setBackground(roundedBg(Color.argb(38, Color.red(accentColor), Color.green(accentColor), Color.blue(accentColor)), 999, 0, 0));
        spHead.addView(spPill);
        specCard.addView(spHead);
        specCard.addView(spacer(8));

        LinearLayout previewBox = new LinearLayout(this);
        previewBox.setOrientation(LinearLayout.VERTICAL);
        previewBox.setPadding(dp(12), dp(10), dp(12), dp(10));
        previewBox.setBackground(roundedBg(surface2Color, 13, dividerColor, 1));
        TextView spTitle = new TextView(this);
        spTitle.setTag("skip_custom_font");
        spTitle.setText("Solstice Drift · 2026");
        spTitle.setTextSize(15f * (curScale / 100f));
        spTitle.setTypeface(resolveTypeface(true, true));
        spTitle.setTextColor(textPrimary);
        previewBox.addView(spTitle);
        TextView spBody = new TextView(this);
        spBody.setTag("skip_custom_font");
        spBody.setText("Poster titles, settings labels, and dock text update live as you tweak font family, scale, and weight.");
        spBody.setTextSize(11.5f * (curScale / 100f));
        spBody.setTypeface(resolveTypeface(false, false));
        spBody.setTextColor(textSecondary);
        spBody.setPadding(0, dp(3), 0, 0);
        previewBox.addView(spBody);
        specCard.addView(previewBox);
        bodyContainer.addView(specCard);
    }

    private String fontWeightName(int w) {
        if (w <= 300) return "Light";
        if (w <= 400) return "Regular";
        if (w <= 500) return "Medium";
        if (w <= 600) return "Semibold";
        return "Bold";
    }

    private void renderAppearanceGlassTab() {
        // Quick Presets card
        LinearLayout presetCard = settingsCard();
        TextView pKicker = label("QUICK PRESETS", 11, true, textSecondary);
        pKicker.setLetterSpacing(0.06f);
        presetCard.addView(pKicker);
        presetCard.addView(spacer(8));
        LinearLayout presetRow = new LinearLayout(this);
        presetRow.setOrientation(LinearLayout.HORIZONTAL);
        String[][] presets = {
            {"liquid", "Liquid"},
            {"frosted", "Subtle"},
            {"accent", "Vibrant"},
            {"solid", "Solid"}
        };
        boolean curTrans = libraryStore.getNavTranslucent();
        String curTint = libraryStore.getNavTintMode();
        String curOp = libraryStore.getNavOpacity();
        boolean curBlur = libraryStore.getNavBlur();
        String curBlurStr = libraryStore.getNavBlurStrength();
        String curGloss = libraryStore.getNavGloss();
        String curPill = libraryStore.getNavPillStyle();
        boolean curGlow = libraryStore.getNavGlow();
        String activePresetId = null;
        if (curTrans && "auto".equals(curTint) && "balanced".equals(curOp) && curBlur && "medium".equals(curBlurStr) && "strong".equals(curGloss) && "glass".equals(curPill) && curGlow) {
            activePresetId = "liquid";
        } else if (curTrans && "auto".equals(curTint) && "subtle".equals(curOp) && curBlur && "light".equals(curBlurStr) && "soft".equals(curGloss) && "glass".equals(curPill) && !curGlow) {
            activePresetId = "frosted";
        } else if (curTrans && "dark".equals(curTint) && "balanced".equals(curOp) && curBlur && "strong".equals(curBlurStr) && "strong".equals(curGloss) && "accent".equals(curPill) && curGlow) {
            activePresetId = "accent";
        } else if (!curTrans && !curBlur && "off".equals(curGloss) && "accent".equals(curPill) && !curGlow) {
            activePresetId = "solid";
        }

        for (int i = 0; i < presets.length; i++) {
            final String pid = presets[i][0];
            final String plbl = presets[i][1];
            boolean pActive = pid.equals(activePresetId);
            TextView pb = label(plbl, 11, true, pActive ? textPrimary : textSecondary);
            pb.setGravity(Gravity.CENTER);
            pb.setPadding(dp(4), dp(8), dp(4), dp(8));
            pb.setBackground(roundedBg(
                pActive ? Color.argb(46, Color.red(accentColor), Color.green(accentColor), Color.blue(accentColor)) : surface2Color,
                11,
                pActive ? accentColor : dividerColor,
                pActive ? 2 : 1
            ));
            pb.setOnClickListener(v -> {
                if ("liquid".equals(pid)) {
                    libraryStore.setNavTranslucent(true);
                    libraryStore.setNavTintMode("auto");
                    libraryStore.setNavOpacity("balanced");
                    libraryStore.setNavBlur(true);
                    libraryStore.setNavBlurStrength("medium");
                    libraryStore.setNavGloss("strong");
                    libraryStore.setNavPillStyle("glass");
                    libraryStore.setNavGlow(true);
                } else if ("frosted".equals(pid)) {
                    libraryStore.setNavTranslucent(true);
                    libraryStore.setNavTintMode("auto");
                    libraryStore.setNavOpacity("subtle");
                    libraryStore.setNavBlur(true);
                    libraryStore.setNavBlurStrength("light");
                    libraryStore.setNavGloss("soft");
                    libraryStore.setNavPillStyle("glass");
                    libraryStore.setNavGlow(false);
                } else if ("accent".equals(pid)) {
                    libraryStore.setNavTranslucent(true);
                    libraryStore.setNavTintMode("dark");
                    libraryStore.setNavOpacity("balanced");
                    libraryStore.setNavBlur(true);
                    libraryStore.setNavBlurStrength("strong");
                    libraryStore.setNavGloss("strong");
                    libraryStore.setNavPillStyle("accent");
                    libraryStore.setNavGlow(true);
                } else {
                    libraryStore.setNavTranslucent(false);
                    libraryStore.setNavBlur(false);
                    libraryStore.setNavGloss("off");
                    libraryStore.setNavPillStyle("accent");
                    libraryStore.setNavGlow(false);
                }
                renderBottomNav();
                renderActiveTab();
                Toast.makeText(this, "Applied " + plbl + " preset", Toast.LENGTH_SHORT).show();
            });
            LinearLayout.LayoutParams pLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            if (i < presets.length - 1) pLp.setMarginEnd(dp(6));
            presetRow.addView(pb, pLp);
        }
        presetCard.addView(presetRow);
        bodyContainer.addView(presetCard);
        bodyContainer.addView(spacer(10));

        // Glass Surface card with nested dependencies
        LinearLayout glassCard = settingsCard();
        LinearLayout gHead = new LinearLayout(this);
        gHead.setOrientation(LinearLayout.HORIZONTAL);
        gHead.setGravity(Gravity.CENTER_VERTICAL);
        TextView gKicker = label("GLASS SURFACE", 11, true, textSecondary);
        gKicker.setLetterSpacing(0.06f);
        gHead.addView(gKicker, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView gPill = label("Android 12+", 10, true, accentColor);
        gPill.setPadding(dp(8), dp(2), dp(8), dp(2));
        gPill.setBackground(roundedBg(Color.argb(38, Color.red(accentColor), Color.green(accentColor), Color.blue(accentColor)), 999, 0, 0));
        gHead.addView(gPill);
        glassCard.addView(gHead);
        glassCard.addView(spacer(6));

        boolean trans = libraryStore.getNavTranslucent();
        boolean blurOn = libraryStore.getNavBlur();
        glassCard.addView(toggleRow("Translucent navigation bar", "Floating frosted dock; turn off for a solid bar",
            trans, v -> {
                libraryStore.setNavTranslucent(v);
                renderBottomNav();
                renderActiveTab();
            }));

        if (!trans) {
            TextView dep = label("Glass tint, frost opacity, blur, and gloss are disabled while using a solid opaque bar.", 11, false, textSecondary);
            dep.setPadding(dp(10), dp(7), dp(10), dp(7));
            dep.setBackground(roundedBg(surface2Color, 9, dividerColor, 1));
            glassCard.addView(spacer(6));
            glassCard.addView(dep);
        }

        LinearLayout nested = new LinearLayout(this);
        nested.setOrientation(LinearLayout.VERTICAL);
        nested.setPadding(dp(12), dp(8), 0, 0);
        nested.setAlpha(trans ? 1f : 0.4f);

        nested.addView(label("Glass tint", 12, true, textPrimary));
        nested.addView(spacer(6));
        nested.addView(segmentedRow(
            new String[][]{{"auto", "Auto"}, {"dark", "Dark"}},
            libraryStore.getNavTintMode(),
            val -> {
                if (!trans) return;
                libraryStore.setNavTintMode(val);
                renderBottomNav();
                renderActiveTab();
            }
        ));
        nested.addView(spacer(10));
        nested.addView(label("Frost opacity", 12, true, textPrimary));
        nested.addView(spacer(6));
        nested.addView(segmentedRow(
            new String[][]{{"subtle", "Subtle"}, {"balanced", "Balanced"}, {"solid", "Solid"}},
            libraryStore.getNavOpacity(),
            val -> {
                if (!trans) return;
                libraryStore.setNavOpacity(val);
                renderBottomNav();
                renderActiveTab();
            }
        ));
        nested.addView(spacer(6));
        nested.addView(toggleRow("Backdrop blur", "Real frosted blur behind the floating dock",
            blurOn, v -> {
                if (!trans) return;
                libraryStore.setNavBlur(v);
                renderBottomNav();
                renderActiveTab();
            }));
        LinearLayout blurNested = new LinearLayout(this);
        blurNested.setOrientation(LinearLayout.VERTICAL);
        blurNested.setPadding(dp(12), dp(4), 0, dp(4));
        blurNested.setAlpha(trans && blurOn ? 1f : 0.4f);
        blurNested.addView(label("Blur strength", 12, true, textPrimary));
        blurNested.addView(spacer(6));
        blurNested.addView(segmentedRow(
            new String[][]{{"light", "Light"}, {"medium", "Medium"}, {"strong", "Strong"}},
            libraryStore.getNavBlurStrength(),
            val -> {
                if (!trans || !blurOn) return;
                libraryStore.setNavBlurStrength(val);
                renderBottomNav();
                renderActiveTab();
            }
        ));
        nested.addView(blurNested);

        nested.addView(spacer(6));
        nested.addView(label("Gloss", 12, true, textPrimary));
        nested.addView(spacer(6));
        nested.addView(segmentedRow(
            new String[][]{{"off", "Off"}, {"soft", "Soft"}, {"strong", "Strong"}},
            libraryStore.getNavGloss(),
            val -> {
                if (!trans) return;
                libraryStore.setNavGloss(val);
                renderBottomNav();
                renderActiveTab();
            }
        ));
        glassCard.addView(nested);
        bodyContainer.addView(glassCard);
        bodyContainer.addView(spacer(10));

        // Active Pill & Motion card
        LinearLayout motionCard = settingsCard();
        TextView mKicker = label("ACTIVE PILL & MOTION", 11, true, textSecondary);
        mKicker.setLetterSpacing(0.06f);
        motionCard.addView(mKicker);
        motionCard.addView(spacer(8));
        motionCard.addView(label("Active pill style", 12, true, textPrimary));
        motionCard.addView(spacer(6));
        motionCard.addView(segmentedRow(
            new String[][]{{"glass", "Glass"}, {"accent", "Accent"}},
            libraryStore.getNavPillStyle(),
            val -> {
                libraryStore.setNavPillStyle(val);
                renderBottomNav();
                renderActiveTab();
            }
        ));
        motionCard.addView(spacer(8));
        motionCard.addView(divider());
        motionCard.addView(toggleRow("Accent glow", "Theme colour glow on active tab and shadows",
            libraryStore.getNavGlow(), v -> {
                libraryStore.setNavGlow(v);
                renderBottomNav();
                renderActiveTab();
            }));
        motionCard.addView(divider());
        motionCard.addView(toggleRow("Smooth motion", "Sliding highlight and tap-shrink feedback",
            libraryStore.getNavMotion(), v -> {
                libraryStore.setNavMotion(v);
                renderBottomNav();
                renderActiveTab();
            }));
        bodyContainer.addView(motionCard);
    }

    private void renderAppearanceTabsTab() {
        LinearLayout visCard = settingsCard();
        LinearLayout vHead = new LinearLayout(this);
        vHead.setOrientation(LinearLayout.HORIZONTAL);
        vHead.setGravity(Gravity.CENTER_VERTICAL);
        TextView vKicker = label("VISIBLE DOCK ITEMS", 11, true, textSecondary);
        vKicker.setLetterSpacing(0.06f);
        vHead.addView(vKicker, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView vPill = label("Positive toggles", 10, true, accentColor);
        vPill.setPadding(dp(8), dp(2), dp(8), dp(2));
        vPill.setBackground(roundedBg(Color.argb(38, Color.red(accentColor), Color.green(accentColor), Color.blue(accentColor)), 999, 0, 0));
        vHead.addView(vPill);
        visCard.addView(vHead);
        visCard.addView(spacer(8));

        LinearLayout lockedRow = new LinearLayout(this);
        lockedRow.setOrientation(LinearLayout.HORIZONTAL);
        lockedRow.setGravity(Gravity.CENTER_VERTICAL);
        lockedRow.setPadding(0, dp(6), 0, dp(8));
        LinearLayout lockedText = new LinearLayout(this);
        lockedText.setOrientation(LinearLayout.VERTICAL);
        lockedText.addView(label("Home & Settings", 13, true, textPrimary));
        lockedText.addView(label("Core navigation stays visible so you don't get locked out", 11, false, textSecondary));
        lockedRow.addView(lockedText, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView alwaysOn = label("Always on", 10, true, textSecondary);
        alwaysOn.setPadding(dp(8), dp(3), dp(8), dp(3));
        alwaysOn.setBackground(roundedBg(surface2Color, 999, dividerColor, 1));
        lockedRow.addView(alwaysOn);
        visCard.addView(lockedRow);
        visCard.addView(divider());

        visCard.addView(toggleRow("Show Library button", "Display Library tab in the dock",
            !libraryStore.getNavHideLibrary(), v -> {
                libraryStore.setNavHideLibrary(!v);
                if (!v && "library".equals(previewDockTab)) previewDockTab = "home";
                renderBottomNav();
                renderActiveTab();
            }));
        visCard.addView(divider());
        visCard.addView(toggleRow("Show Telegram button", "Display Telegram shortcut in the dock",
            !libraryStore.getNavHideTelegram(), v -> {
                libraryStore.setNavHideTelegram(!v);
                if (!v && "telegram".equals(previewDockTab)) previewDockTab = "home";
                renderBottomNav();
                renderActiveTab();
            }));
        visCard.addView(divider());
        visCard.addView(toggleRow("Show floating Search button", "Display the detached Search circle beside the dock",
            !libraryStore.getNavHideSearch(), v -> {
                libraryStore.setNavHideSearch(!v);
                renderBottomNav();
                renderActiveTab();
            }));
        bodyContainer.addView(visCard);
        bodyContainer.addView(spacer(10));

        LinearLayout sizeCard = settingsCard();
        TextView sKicker = label("SIZING & BEHAVIOUR", 11, true, textSecondary);
        sKicker.setLetterSpacing(0.06f);
        sizeCard.addView(sKicker);
        sizeCard.addView(spacer(8));
        sizeCard.addView(label("Navigation bar labels", 12, true, textPrimary));
        sizeCard.addView(spacer(6));
        sizeCard.addView(segmentedRow(
            new String[][]{{"show", "All"}, {"active", "Active only"}, {"hide", "Hidden"}},
            libraryStore.getNavLabelMode(),
            val -> {
                libraryStore.setNavLabelMode(val);
                renderBottomNav();
                renderActiveTab();
            }
        ));
        sizeCard.addView(spacer(8));
        sizeCard.addView(divider());
        sizeCard.addView(toggleRow("Compact height", "Narrow dock height, spacing, and button padding",
            libraryStore.getNavNarrow(), v -> {
                libraryStore.setNavNarrow(v);
                renderBottomNav();
                renderActiveTab();
            }));
        sizeCard.addView(divider());
        sizeCard.addView(toggleRow("Auto-hide on scroll", "Slide away when scrolling down, return on scroll up",
            libraryStore.getNavAutoHideScroll(), v -> {
                libraryStore.setNavAutoHideScroll(v);
                if (!v) setNavDockHidden(false);
                renderActiveTab();
            }));
        bodyContainer.addView(sizeCard);
        bodyContainer.addView(spacer(10));

        LinearLayout resetBtn = new LinearLayout(this);
        resetBtn.setOrientation(LinearLayout.HORIZONTAL);
        resetBtn.setGravity(Gravity.CENTER_VERTICAL);
        resetBtn.setPadding(dp(14), dp(12), dp(14), dp(12));
        resetBtn.setBackground(roundedBg(Color.argb(26, 217, 93, 76), 14, Color.argb(90, 217, 93, 76), 1));
        LinearLayout resetCopy = new LinearLayout(this);
        resetCopy.setOrientation(LinearLayout.VERTICAL);
        resetCopy.addView(label("Reset Navigation Bar", 13, true, Color.parseColor("#F08A7C")));
        resetCopy.addView(label("Restore default liquid glass style and visible tabs", 11, false, textSecondary));
        resetBtn.addView(resetCopy, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        ImageView resetIcon = new ImageView(this);
        resetIcon.setImageDrawable(UiIcons.get("refresh", Color.parseColor("#F08A7C")));
        LinearLayout.LayoutParams riLp = new LinearLayout.LayoutParams(dp(18), dp(18));
        riLp.setMarginStart(dp(10));
        resetBtn.addView(resetIcon, riLp);
        resetBtn.setOnClickListener(v -> showResetNavDialog());
        HostUiBridge.applyBoundedRipple(resetBtn);
        bodyContainer.addView(resetBtn);
    }

    private void showResetNavDialog() {
        new AlertDialog.Builder(this)
            .setTitle("Reset Navigation Bar?")
            .setMessage("This restores the default Liquid Glass style, Balanced frost, Medium blur, Strong gloss, Hidden labels, and default visible tabs. Your Theme and Poster settings stay unchanged.")
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Reset bar", (d, w) -> {
                libraryStore.resetNavBarPrefs();
                setNavDockHidden(false);
                renderBottomNav();
                renderActiveTab();
                Toast.makeText(this, "Navigation Bar reset to defaults", Toast.LENGTH_SHORT).show();
            })
            .show();
    }

    private void renderHomePage() {
        // 4-tab pill bar: Hero | Catalog | Cards | Rows
        LinearLayout tabBar = new LinearLayout(this);
        tabBar.setOrientation(LinearLayout.HORIZONTAL);
        tabBar.setPadding(dp(4), dp(4), dp(4), dp(4));
        tabBar.setBackground(roundedBg(surfaceColor, 999, dividerColor, 1));
        String[][] tabs = {
            {"hero", "Hero"},
            {"catalog", "Catalog"},
            {"cards", "Cards"},
            {"rows", "Rows"}
        };
        for (String[] t : tabs) {
            final String tabId = t[0];
            boolean active = tabId.equals(homeLayoutTab);
            TextView tv = new TextView(this);
            tv.setText(t[1]);
            tv.setTextSize(12f);
            tv.setTypeface(resolveTypeface(active, false));
            tv.setTextColor(active ? onAccentColor : textSecondary);
            tv.setGravity(Gravity.CENTER);
            tv.setSingleLine(true);
            tv.setIncludeFontPadding(false);
            tv.setPadding(dp(6), dp(8), dp(6), dp(8));
            if (active) {
                tv.setBackground(roundedBg(accentColor, 999, 0, 0));
            } else {
                HostUiBridge.applyBoundedRipple(tv);
            }
            tv.setOnClickListener(v -> {
                if (!tabId.equals(homeLayoutTab)) {
                    homeLayoutTab = tabId;
                    renderActiveTab();
                }
            });
            tabBar.addView(tv, new LinearLayout.LayoutParams(0, dp(34), 1f));
        }
        LinearLayout.LayoutParams barLp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        );
        barLp.bottomMargin = dp(12);
        bodyContainer.addView(tabBar, barLp);

        switch (homeLayoutTab) {
            case "catalog":
                renderHomeCatalogTab();
                break;
            case "cards":
                renderHomeCardsTab();
                break;
            case "rows":
                renderRowEditor();
                break;
            default:
                renderHomeHeroTab();
                break;
        }
    }

    private LinearLayout buildLivePreviewHeader(String title, boolean visible, Runnable onToggle) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(2), dp(2), dp(2), dp(8));

        View dot = new View(this);
        dot.setBackground(roundedBg(accentColor, 999, 0, 0));
        LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(dp(7), dp(7));
        dlp.rightMargin = dp(6);
        row.addView(dot, dlp);

        TextView titleTv = label(title, 11, true, textSecondary);
        titleTv.setLetterSpacing(0.06f);
        row.addView(titleTv, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView toggleTv = label(visible ? "Hide" : "Show", 12, true, accentColor);
        toggleTv.setPadding(dp(8), dp(4), dp(2), dp(4));
        toggleTv.setOnClickListener(v -> onToggle.run());
        row.addView(toggleTv);
        return row;
    }

    private List<JSONObject> getHeroPreviewSlides() {
        if (!heroItems.isEmpty()) {
            int max = Math.min(heroItems.size(), 5);
            return new ArrayList<>(heroItems.subList(0, max));
        }
        List<JSONObject> fallback = new ArrayList<>();
        String[][] demo = {
            {"demo-1", "En Nombre De Otro", "movie", "2026", "Thriller", "126 min", "A relentless detective uncovers a hidden double life."},
            {"demo-2", "Solstice Drift", "series", "2026", "Sci-Fi", "52 min", "An orbital salvage crew intercepts an impossible signal."},
            {"demo-3", "Meridian", "movie", "2025", "Drama", "118 min", "Two estranged siblings cross an icy archipelago at dusk."}
        };
        for (String[] d : demo) {
            try {
                JSONObject o = new JSONObject();
                o.put("id", d[0]);
                o.put("name", d[1]);
                o.put("type", d[2]);
                o.put("releaseInfo", d[3]);
                o.put("genres", new JSONArray().put(d[4]));
                o.put("runtime", d[5]);
                o.put("description", d[6]);
                fallback.add(o);
            } catch (Throwable ignored) {}
        }
        return fallback;
    }

    private void renderHomeHeroTab() {
        bodyContainer.addView(buildLivePreviewHeader("LIVE HERO PREVIEW", showLiveHeroPreview, () -> {
            showLiveHeroPreview = !showLiveHeroPreview;
            renderActiveTab();
        }));

        String activeHeroStyle = libraryStore.getHeroStyle();
        boolean showWatch = libraryStore.getHeroShowWatch();
        boolean showSave = libraryStore.getHeroShowSave();
        boolean showInfo = libraryStore.getHeroShowInfo();
        boolean showDesc = libraryStore.getHeroShowDescription();
        boolean showDots = libraryStore.getHeroShowDots();

        if (showLiveHeroPreview) {
            List<JSONObject> slides = getHeroPreviewSlides();
            int safeCount = Math.max(1, slides.size());
            int safeIdx = Math.floorMod(heroIndex, safeCount);
            JSONObject cur = slides.get(safeIdx);
            String curTitle = cur.optString("name", "Featured");
            String curType = cur.optString("type", "movie");
            String curYear = cur.optString("releaseInfo", "");
            if (curYear.length() > 4) curYear = curYear.substring(0, 4);
            String curDuration = cur.optString("runtime", "series".equals(curType) ? "Series" : "2h 08m").trim();
            if (curDuration.isEmpty()) curDuration = "series".equals(curType) ? "Series" : "2h 08m";
            String curGenre = "series".equals(curType) ? "Series" : "Movie";
            JSONArray gArr = cur.optJSONArray("genres");
            if (gArr != null && gArr.length() > 0 && !gArr.optString(0, "").trim().isEmpty()) {
                curGenre = gArr.optString(0, "").trim();
            }
            String curDesc = cur.optString("description", "").trim();

            LinearLayout previewBox = new LinearLayout(this);
            previewBox.setOrientation(LinearLayout.VERTICAL);
            previewBox.setGravity(Gravity.CENTER_HORIZONTAL);
            previewBox.setPadding(dp(12), dp(12), dp(12), dp(12));
            previewBox.setBackground(roundedBg(Color.rgb(14, 17, 21), 18, dividerColor, 1));

            // Miniature visual stage
            FrameLayout stage = new FrameLayout(this);
            stage.setClipChildren(false);
            stage.setClipToPadding(false);
            if ("fanned-deck".equals(activeHeroStyle) || "centered-peek".equals(activeHeroStyle)) {
                boolean isDeck = "fanned-deck".equals(activeHeroStyle);
                int cw = dp(isDeck ? 68 : 146);
                int ch = dp(isDeck ? 96 : 84);
                for (int offset : new int[]{-2, 2, -1, 1, 0}) {
                    if (Math.abs(offset) >= safeCount && offset != 0) continue;
                    int sIdx = Math.floorMod(safeIdx + offset, safeCount);
                    JSONObject sObj = slides.get(sIdx);
                    String art = !sObj.optString("poster", "").isEmpty()
                        ? sObj.optString("poster", "") : sObj.optString("background", "");
                    FrameLayout card = new FrameLayout(this);
                    int fillC = offset == 0 ? Color.rgb(34, 40, 48) : Color.rgb(24, 29, 36);
                    card.setBackground(roundedBg(fillC, isDeck ? 10 : 12, Color.argb(64, 255, 255, 255), 1));
                    card.setClipToOutline(true);
                    card.setOutlineProvider(new android.view.ViewOutlineProvider() {
                        @Override
                        public void getOutline(View view, android.graphics.Outline outline) {
                            outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), dp(isDeck ? 10 : 12));
                        }
                    });
                    if (!art.isEmpty()) {
                        ImageView iv = new ImageView(this);
                        iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
                        card.addView(iv, new FrameLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
                        PosterLoader.load(iv, art, dp(180), dp(isDeck ? 10 : 12));
                    }
                    float scale = offset == 0 ? 1.0f : (Math.abs(offset) == 1 ? 0.88f : 0.78f);
                    card.setScaleX(scale);
                    card.setScaleY(scale);
                    card.setTranslationX(dp(isDeck ? offset * 28 : offset * 76));
                    if (isDeck) {
                        card.setRotation(offset * 7f);
                        card.setTranslationY(dp(Math.abs(offset) * 4));
                    }
                    card.setAlpha(offset == 0 ? 1.0f : (Math.abs(offset) == 1 ? 0.80f : 0.56f));
                    final int targetSlide = sIdx;
                    card.setOnClickListener(v -> {
                        heroIndex = targetSlide;
                        renderActiveTab();
                    });
                    stage.addView(card, new FrameLayout.LayoutParams(cw, ch, Gravity.CENTER));
                }
                LinearLayout.LayoutParams stLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, dp(isDeck ? 108 : 94));
                stLp.bottomMargin = dp(8);
                previewBox.addView(stage, stLp);
            } else {
                boolean isRounded = "portrait-rounded".equals(activeHeroStyle);
                FrameLayout pBox = new FrameLayout(this);
                int rad = isRounded ? 14 : 10;
                pBox.setBackground(roundedBg(Color.rgb(22, 24, 34), rad, isRounded ? Color.argb(46, 255, 255, 255) : 0, isRounded ? 1 : 0));
                pBox.setClipToOutline(true);
                pBox.setOutlineProvider(new android.view.ViewOutlineProvider() {
                    @Override
                    public void getOutline(View view, android.graphics.Outline outline) {
                        outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), dp(rad));
                    }
                });
                String pArt = !cur.optString("background", "").isEmpty()
                    ? cur.optString("background", "") : cur.optString("poster", "");
                if (!pArt.isEmpty()) {
                    ImageView iv = new ImageView(this);
                    iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
                    pBox.addView(iv, new FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
                    PosterLoader.load(iv, pArt, dp(320), dp(rad));
                }
                View shade = new View(this);
                shade.setBackground(new GradientDrawable(
                    GradientDrawable.Orientation.TOP_BOTTOM,
                    new int[]{Color.TRANSPARENT, Color.argb(210, 14, 17, 21)}
                ));
                pBox.addView(shade, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
                TextView badge = label("series".equals(curType) ? "New Season" : "Featured", 9, true, Color.WHITE);
                badge.setPadding(dp(8), dp(3), dp(8), dp(3));
                badge.setBackground(roundedBg(Color.argb(150, 0, 0, 0), 999, Color.argb(44, 255, 255, 255), 1));
                FrameLayout.LayoutParams bLp = new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP | Gravity.END);
                bLp.setMargins(0, dp(8), dp(8), 0);
                pBox.addView(badge, bLp);
                LinearLayout.LayoutParams pbLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, dp(100));
                pbLp.bottomMargin = dp(8);
                previewBox.addView(pBox, pbLp);
            }

            TextView pvTitle = label(curTitle.toUpperCase(Locale.US), 13, true, Color.WHITE);
            pvTitle.setTag("title_font");
            pvTitle.setTypeface(resolveTypeface(true, true));
            pvTitle.setLetterSpacing(0.08f);
            pvTitle.setGravity(Gravity.CENTER);
            pvTitle.setSingleLine(true);
            pvTitle.setEllipsize(TextUtils.TruncateAt.END);
            previewBox.addView(pvTitle);

            LinearLayout chipsRow = new LinearLayout(this);
            chipsRow.setOrientation(LinearLayout.HORIZONTAL);
            chipsRow.setGravity(Gravity.CENTER);
            chipsRow.setPadding(0, dp(4), 0, dp(4));
            if (!curYear.isEmpty()) {
                TextView yTv = label(curYear, 10, false, Color.argb(210, 255, 255, 255));
                yTv.setPadding(dp(4), 0, dp(4), 0);
                chipsRow.addView(yTv);
            }
            for (String chipText : new String[]{curGenre, curDuration}) {
                if (chipText == null || chipText.isEmpty()) continue;
                TextView cTv = label(chipText, 9, true, Color.argb(225, 255, 255, 255));
                cTv.setPadding(dp(8), dp(3), dp(8), dp(3));
                cTv.setBackground(roundedBg(Color.argb(24, 255, 255, 255), 999, Color.argb(38, 255, 255, 255), 1));
                LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                clp.setMargins(dp(3), 0, dp(3), 0);
                chipsRow.addView(cTv, clp);
            }
            previewBox.addView(chipsRow);

            if (showDesc && !curDesc.isEmpty()) {
                TextView dTv = label(curDesc, 10, false, Color.argb(185, 226, 232, 240));
                dTv.setSingleLine(true);
                dTv.setEllipsize(TextUtils.TruncateAt.END);
                dTv.setGravity(Gravity.CENTER);
                dTv.setPadding(dp(8), 0, dp(8), dp(4));
                previewBox.addView(dTv);
            }

            if (showWatch || showSave || showInfo) {
                LinearLayout actRow = new LinearLayout(this);
                actRow.setOrientation(LinearLayout.HORIZONTAL);
                actRow.setGravity(Gravity.CENTER);
                actRow.setPadding(0, dp(2), 0, dp(4));
                if (showWatch) {
                    TextView wBtn = label("▶  Watch", 10, true, Color.BLACK);
                    wBtn.setPadding(dp(10), dp(4), dp(10), dp(4));
                    wBtn.setBackground(roundedBg(Color.WHITE, 999, 0, 0));
                    LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                    lp.setMargins(dp(3), 0, dp(3), 0);
                    actRow.addView(wBtn, lp);
                }
                if (showSave) {
                    TextView sBtn = label("Save", 10, true, Color.WHITE);
                    sBtn.setPadding(dp(10), dp(4), dp(10), dp(4));
                    sBtn.setBackground(roundedBg(Color.argb(30, 255, 255, 255), 999, Color.argb(42, 255, 255, 255), 1));
                    LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                    lp.setMargins(dp(3), 0, dp(3), 0);
                    actRow.addView(sBtn, lp);
                }
                if (showInfo) {
                    TextView iBtn = label("Info", 10, true, Color.WHITE);
                    iBtn.setPadding(dp(10), dp(4), dp(10), dp(4));
                    iBtn.setBackground(roundedBg(Color.argb(30, 255, 255, 255), 999, Color.argb(42, 255, 255, 255), 1));
                    LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                    lp.setMargins(dp(3), 0, dp(3), 0);
                    actRow.addView(iBtn, lp);
                }
                previewBox.addView(actRow);
            }

            if (showDots && safeCount > 1) {
                LinearLayout dotsRow = new LinearLayout(this);
                dotsRow.setOrientation(LinearLayout.HORIZONTAL);
                dotsRow.setGravity(Gravity.CENTER);
                dotsRow.setPadding(0, dp(4), 0, 0);
                for (int i = 0; i < safeCount; i++) {
                    final int dotIdx = i;
                    boolean curDot = i == safeIdx;
                    View dot = new View(this);
                    dot.setBackground(roundedBg(curDot ? Color.WHITE : Color.argb(80, 255, 255, 255), 999, 0, 0));
                    dot.setOnClickListener(v -> {
                        heroIndex = dotIdx;
                        renderActiveTab();
                    });
                    LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(dp(curDot ? 16 : 5), dp(5));
                    dlp.setMargins(dp(3), 0, dp(3), 0);
                    dotsRow.addView(dot, dlp);
                }
                previewBox.addView(dotsRow);
            }

            LinearLayout.LayoutParams pBoxLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            pBoxLp.bottomMargin = dp(12);
            bodyContainer.addView(previewBox, pBoxLp);
        }

        // HERO STYLE 2x2 Grid Card
        String[][] heroPresets = {
            {"centered-peek", "Centered Peek", "Horizontal peek cards with ambient wash and centered wordmark."},
            {"portrait-fade", "Portrait Fade", "Full-bleed portrait hero fading seamlessly into catalog rows."},
            {"portrait-rounded", "Portrait Rounded", "Rounded portrait card hero with circular countdown ring dots."},
            {"fanned-deck", "Fanned Deck", "3D fanned poster stack with blurred ambient backdrop glow."}
        };
        String activeHeroLabel = "Centered Peek";
        String activeHeroDesc = heroPresets[0][2];
        for (String[] hp : heroPresets) {
            if (hp[0].equals(activeHeroStyle)) {
                activeHeroLabel = hp[1];
                activeHeroDesc = hp[2];
                break;
            }
        }

        LinearLayout heroStyleCard = settingsCard();
        heroStyleCard.setContentDescription("Hero style");
        LinearLayout hsHead = new LinearLayout(this);
        hsHead.setOrientation(LinearLayout.HORIZONTAL);
        hsHead.setGravity(Gravity.CENTER_VERTICAL);
        TextView hsTitle = label("HERO STYLE", 11, true, textSecondary);
        hsTitle.setLetterSpacing(0.06f);
        hsHead.addView(hsTitle, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView hsPill = label(activeHeroLabel, 11, true, accentColor);
        hsPill.setPadding(dp(10), dp(3), dp(10), dp(3));
        hsPill.setBackground(roundedBg(Color.argb(38, Color.red(accentColor), Color.green(accentColor), Color.blue(accentColor)), 999, 0, 0));
        hsHead.addView(hsPill);
        heroStyleCard.addView(hsHead);
        heroStyleCard.addView(spacer(10));

        for (int r = 0; r < 2; r++) {
            LinearLayout gRow = new LinearLayout(this);
            gRow.setOrientation(LinearLayout.HORIZONTAL);
            for (int c = 0; c < 2; c++) {
                int idx = r * 2 + c;
                final String presetId = heroPresets[idx][0];
                boolean selected = presetId.equals(activeHeroStyle);
                TextView btn = new TextView(this);
                btn.setText(heroPresets[idx][1]);
                btn.setTextSize(12f);
                btn.setTypeface(resolveTypeface(selected, false));
                btn.setTextColor(selected ? onAccentColor : textPrimary);
                btn.setGravity(Gravity.CENTER);
                btn.setSingleLine(true);
                btn.setEllipsize(TextUtils.TruncateAt.END);
                btn.setBackground(roundedBg(selected ? accentColor : bgColor, 12, selected ? accentColor : dividerColor, 1));
                btn.setOnClickListener(v -> {
                    if (!presetId.equals(libraryStore.getHeroStyle())) {
                        libraryStore.setHeroStyle(presetId);
                        renderActiveTab();
                    }
                });
                LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(0, dp(40), 1f);
                if (c == 0) blp.rightMargin = dp(8);
                gRow.addView(btn, blp);
            }
            LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            if (r == 0) rlp.bottomMargin = dp(8);
            heroStyleCard.addView(gRow, rlp);
        }
        heroStyleCard.addView(spacer(10));
        heroStyleCard.addView(label(activeHeroDesc, 11, false, textSecondary));
        LinearLayout.LayoutParams hscLp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        hscLp.bottomMargin = dp(12);
        bodyContainer.addView(heroStyleCard, hscLp);

        // HERO ACTION BUTTONS Card
        LinearLayout heroBtnCard = settingsCard();
        heroBtnCard.setContentDescription("Hero elements");
        TextView hbTitle = label("HERO ACTION BUTTONS", 11, true, textSecondary);
        hbTitle.setLetterSpacing(0.06f);
        heroBtnCard.addView(hbTitle);
        heroBtnCard.addView(spacer(6));
        heroBtnCard.addView(toggleRow("Watch button", "Primary play action in hero",
            showWatch, v -> { libraryStore.setHeroShowWatch(v); renderActiveTab(); }));
        heroBtnCard.addView(divider());
        heroBtnCard.addView(toggleRow("Save button", "Add or remove from library in hero",
            showSave, v -> { libraryStore.setHeroShowSave(v); renderActiveTab(); }));
        heroBtnCard.addView(divider());
        heroBtnCard.addView(toggleRow("Info button", "Open full title details from hero",
            showInfo, v -> { libraryStore.setHeroShowInfo(v); renderActiveTab(); }));
        LinearLayout.LayoutParams hbcLp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        hbcLp.bottomMargin = dp(12);
        bodyContainer.addView(heroBtnCard, hbcLp);

        // HERO DISPLAY & CAROUSEL Card
        LinearLayout heroDispCard = settingsCard();
        TextView hdTitle = label("HERO DISPLAY & CAROUSEL", 11, true, textSecondary);
        hdTitle.setLetterSpacing(0.06f);
        heroDispCard.addView(hdTitle);
        heroDispCard.addView(spacer(6));
        heroDispCard.addView(toggleRow("Description", "Short synopsis text inside hero",
            showDesc, v -> { libraryStore.setHeroShowDescription(v); renderActiveTab(); }));
        heroDispCard.addView(divider());
        heroDispCard.addView(toggleRow("Slide dots", "Carousel slide indicators in hero",
            showDots, v -> { libraryStore.setHeroShowDots(v); renderActiveTab(); }));
        heroDispCard.addView(divider());
        heroDispCard.addView(toggleRow("Auto-rotate hero", "Cycle featured titles automatically on Home",
            libraryStore.getAutoRotateHero(), v -> libraryStore.setAutoRotateHero(v)));
        bodyContainer.addView(heroDispCard);
    }

    private void renderHomeCatalogTab() {
        LinearLayout shelfCard = settingsCard();
        TextView sgTitle = label("HOME SHELF GRID", 11, true, textSecondary);
        sgTitle.setLetterSpacing(0.06f);
        shelfCard.addView(sgTitle);
        shelfCard.addView(spacer(10));
        shelfCard.addView(label("Shelf rows per catalog", 13, true, textPrimary));
        shelfCard.addView(spacer(2));
        shelfCard.addView(label("Choose how many horizontal rows each catalog shows.", 11, false, textSecondary));
        shelfCard.addView(spacer(8));
        shelfCard.addView(segmentedRow(
            new String[][]{{"1", "1"}, {"2", "2"}, {"3", "3"}, {"4", "4"}},
            String.valueOf(libraryStore.getShelfRows()),
            val -> libraryStore.setShelfRows(Integer.parseInt(val))
        ));
        shelfCard.addView(spacer(10));
        shelfCard.addView(divider());
        shelfCard.addView(toggleRow("Hide watched titles", "Skip completed items on Home",
            libraryStore.getHideWatched(), v -> libraryStore.setHideWatched(v)));
        LinearLayout.LayoutParams scLp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        scLp.bottomMargin = dp(12);
        bodyContainer.addView(shelfCard, scLp);

        LinearLayout colCard = settingsCard();
        TextView clTitle = label("COLLECTIONS & LIBRARY", 11, true, textSecondary);
        clTitle.setLetterSpacing(0.06f);
        colCard.addView(clTitle);
        colCard.addView(spacer(10));
        colCard.addView(label("Inside collections", 13, true, textPrimary));
        colCard.addView(spacer(6));
        colCard.addView(segmentedRow(
            new String[][]{{"auto", "Auto"}, {"tabs", "Tabs"}, {"rows", "Rows"}},
            libraryStore.getFolderView(),
            val -> libraryStore.setFolderView(val)
        ));
        colCard.addView(spacer(6));
        colCard.addView(label("Auto uses the view saved in each collection.", 11, false, textSecondary));
        colCard.addView(spacer(10));
        colCard.addView(divider());
        colCard.addView(spacer(10));
        colCard.addView(label("Default library sort", 13, true, textPrimary));
        colCard.addView(spacer(6));
        colCard.addView(segmentedRow(
            new String[][]{{"recent", "Recent"}, {"title", "A–Z"}, {"year", "Year"}},
            libraryStore.getLibrarySort(),
            val -> libraryStore.setLibrarySort(val)
        ));
        bodyContainer.addView(colCard);
    }

    private int depthGlowAlphaInt() {
        String glow = libraryStore.getDepthEdgeGlow();
        if ("bold".equals(glow)) return 173;      // ~0.68
        if ("balanced".equals(glow)) return 107;  // ~0.42
        return 56;                                 // ~0.22
    }

    private int depthSheenAlphaInt() {
        String sheen = libraryStore.getDepthTopSheen();
        if ("off".equals(sheen)) return 0;
        if ("bright".equals(sheen)) return 82;    // ~0.32
        return 41;                                 // ~0.16
    }

    private void addDepthOverlay(FrameLayout container, int radiusDp, boolean enabled) {
        if (!enabled) return;
        int sheenA = depthSheenAlphaInt();
        if (sheenA > 0) {
            View sheen = new View(this);
            sheen.setBackground(new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{Color.argb(sheenA, 255, 255, 255), Color.TRANSPARENT}
            ));
            container.addView(sheen, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        }
        String coverage = libraryStore.getDepthEdgeCoverage();
        int glowA = depthGlowAlphaInt();
        if ("top".equals(coverage)) {
            View topEdge = new View(this);
            topEdge.setBackgroundColor(Color.argb(glowA, 255, 255, 255));
            container.addView(topEdge, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, dp(1)), Gravity.TOP));
        } else {
            View stroke = new View(this);
            int strokeA = "full".equals(coverage) ? glowA : Math.round(glowA * 0.6f);
            stroke.setBackground(roundedBg(Color.TRANSPARENT, radiusDp, Color.argb(strokeA, 255, 255, 255), 1));
            container.addView(stroke, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        }
    }

    private void renderHomeCardsTab() {
        bodyContainer.addView(buildLivePreviewHeader("LIVE CARD PREVIEW", showLiveCardPreview, () -> {
            showLiveCardPreview = !showLiveCardPreview;
            renderActiveTab();
        }));

        int widthDp = libraryStore.getPosterWidthDp();
        int heightDp = libraryStore.getPosterHeightDp();
        int radiusDp = libraryStore.getPosterRadiusDp();
        String widthPreset = libraryStore.getPosterWidthPreset();
        String radiusPreset = libraryStore.getPosterRadiusPreset();
        String widthLabel = libraryStore.getPosterWidthLabel();
        String radiusLabel = libraryStore.getPosterRadiusLabel();
        boolean landscape = libraryStore.getLandscapePosters();
        boolean hideLabels = libraryStore.getHidePosterLabels();
        boolean alwaysBackdrop = libraryStore.getAlwaysBackdropLogo();
        boolean showInLibBadge = libraryStore.getShowInLibraryBadge();
        boolean depthEnabled = libraryStore.getDepthEnabled();

        if (showLiveCardPreview) {
            LinearLayout previewCard = settingsCard();
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);

            int pvW = Math.round(widthDp * 0.62f);
            int pvH = Math.round(heightDp * 0.62f);
            int pvRad = Math.min(radiusDp, Math.min(pvW, pvH) / 2);

            LinearLayout sampleCol = new LinearLayout(this);
            sampleCol.setOrientation(LinearLayout.VERTICAL);
            sampleCol.setGravity(Gravity.CENTER_HORIZONTAL);

            FrameLayout sampleFrame = new FrameLayout(this);
            sampleFrame.setBackground(roundedBg(surface2Color, pvRad, dividerColor, 1));
            sampleFrame.setClipToOutline(true);
            sampleFrame.setOutlineProvider(new android.view.ViewOutlineProvider() {
                @Override
                public void getOutline(View view, android.graphics.Outline outline) {
                    outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), dp(pvRad));
                }
            });
            View gradView = new View(this);
            boolean showBackdropMode = landscape && alwaysBackdrop;
            gradView.setBackground(new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                showBackdropMode
                    ? new int[]{Color.rgb(168, 22, 58), Color.rgb(22, 16, 24)}
                    : new int[]{Color.rgb(46, 52, 64), Color.rgb(22, 26, 34)}
            ));
            sampleFrame.addView(gradView, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

            addDepthOverlay(sampleFrame, pvRad, depthEnabled);

            if (showBackdropMode) {
                TextView logoTxt = label("SOLSTICE", 9, true, Color.WHITE);
                logoTxt.setTag("title_font");
                logoTxt.setTypeface(resolveTypeface(true, true));
                FrameLayout.LayoutParams lLp = new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                    Gravity.BOTTOM | Gravity.START);
                lLp.setMargins(dp(6), 0, 0, dp(5));
                sampleFrame.addView(logoTxt, lLp);
            }

            if (showInLibBadge) {
                TextView inLib = label("In library", 8, true, onAccentColor);
                inLib.setPadding(dp(6), dp(2), dp(6), dp(2));
                inLib.setBackground(roundedBg(accentColor, 999, 0, 0));
                FrameLayout.LayoutParams ilp = new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                    Gravity.TOP | Gravity.END);
                ilp.setMargins(0, dp(6), dp(6), 0);
                sampleFrame.addView(inLib, ilp);
            }

            sampleCol.addView(sampleFrame, new LinearLayout.LayoutParams(dp(pvW), dp(pvH)));
            if (!hideLabels) {
                TextView st = label("Solstice Drift", 10, true, textPrimary);
                st.setTag("title_font");
                st.setTypeface(resolveTypeface(true, true));
                st.setPadding(0, dp(5), 0, 0);
                sampleCol.addView(st);
            }
            LinearLayout.LayoutParams scColLp = new LinearLayout.LayoutParams(
                dp(116), ViewGroup.LayoutParams.WRAP_CONTENT);
            scColLp.rightMargin = dp(14);
            row.addView(sampleCol, scColLp);

            LinearLayout specCol = new LinearLayout(this);
            specCol.setOrientation(LinearLayout.VERTICAL);
            TextView wSpec = label("Width: " + widthDp + "dp", 12, true, textPrimary);
            wSpec.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
            wSpec.setFontFeatureSettings("tnum");
            TextView rSpec = label("Corner radius: " + radiusDp + "dp", 12, true, textPrimary);
            rSpec.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
            rSpec.setFontFeatureSettings("tnum");
            rSpec.setPadding(0, dp(4), 0, dp(4));
            TextView hSpec = label("Height: " + heightDp + "dp", 12, false, textSecondary);
            hSpec.setTypeface(Typeface.MONOSPACE);
            hSpec.setFontFeatureSettings("tnum");
            specCol.addView(wSpec);
            specCol.addView(rSpec);
            specCol.addView(hSpec);
            row.addView(specCol, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            previewCard.addView(row);
            LinearLayout.LayoutParams pCardLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            pCardLp.bottomMargin = dp(12);
            bodyContainer.addView(previewCard, pCardLp);
        }

        // CARD 1: POSTER CARD STYLE
        LinearLayout card = settingsCard();
        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.TOP);
        LinearLayout headLeft = new LinearLayout(this);
        headLeft.setOrientation(LinearLayout.VERTICAL);
        TextView pTitle = label("POSTER CARD STYLE", 11, true, textSecondary);
        pTitle.setLetterSpacing(0.06f);
        headLeft.addView(pTitle);
        headLeft.addView(spacer(2));
        headLeft.addView(label("Tune card width and corner radius.", 11, false, textSecondary));
        head.addView(headLeft, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView resetBtn = label("Reset to Default", 11, true, accentColor);
        resetBtn.setPadding(dp(8), dp(2), 0, dp(4));
        resetBtn.setOnClickListener(v -> {
            libraryStore.setPosterWidthPreset("compact");
            libraryStore.setPosterRadiusPreset("pill");
            libraryStore.setLandscapePosters(false);
            libraryStore.setHidePosterLabels(true);
            libraryStore.setAlwaysBackdropLogo(false);
            libraryStore.setShowInLibraryBadge(true);
            Toast.makeText(this, "Poster Card Style reset", Toast.LENGTH_SHORT).show();
            renderActiveTab();
        });
        head.addView(resetBtn);
        card.addView(head);
        card.addView(spacer(12));

        card.addView(label("Width (" + widthLabel + ")", 12, true, textPrimary));
        card.addView(spacer(6));
        String[][] widthOpts = {
            {"compact", "Compact"}, {"dense", "Dense"}, {"standard", "Standard"},
            {"balanced", "Balanced"}, {"comfort", "Comfort"}, {"large", "Large"}
        };
        card.addView(buildCardOptionGrid(widthOpts, widthPreset, val -> {
            libraryStore.setPosterWidthPreset(val);
            renderActiveTab();
        }));
        card.addView(spacer(12));

        card.addView(label("Corner Radius (" + radiusLabel + ")", 12, true, textPrimary));
        card.addView(spacer(6));
        String[][] radiusOpts = {
            {"sharp", "Sharp"}, {"subtle", "Subtle"}, {"classic", "Classic"},
            {"rounded", "Rounded"}, {"pill", "Pill"}
        };
        card.addView(buildCardOptionGrid(radiusOpts, radiusPreset, val -> {
            libraryStore.setPosterRadiusPreset(val);
            renderActiveTab();
        }));
        card.addView(spacer(10));
        card.addView(divider());
        card.addView(toggleRow("Landscape Posters", "",
            landscape, v -> { libraryStore.setLandscapePosters(v); renderActiveTab(); }));
        card.addView(toggleRow("Hide labels", "",
            hideLabels, v -> { libraryStore.setHidePosterLabels(v); renderActiveTab(); }));
        View backdropRow = toggleRow("Always backdrop with logo for landscape posters", "",
            alwaysBackdrop, v -> {
                if (!landscape) return;
                libraryStore.setAlwaysBackdropLogo(v);
                renderActiveTab();
            });
        if (!landscape) {
            backdropRow.setAlpha(0.4f);
            backdropRow.setEnabled(false);
        }
        card.addView(backdropRow);
        card.addView(toggleRow("Show \"In library\" badge", "",
            showInLibBadge, v -> { libraryStore.setShowInLibraryBadge(v); renderActiveTab(); }));
        LinearLayout.LayoutParams c1Lp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        c1Lp.bottomMargin = dp(12);
        bodyContainer.addView(card, c1Lp);

        // CARD 2: CUSTOM POSTER SOURCE
        LinearLayout urlCard = settingsCard();
        TextView uTitle = label("CUSTOM POSTER SOURCE", 11, true, textSecondary);
        uTitle.setLetterSpacing(0.06f);
        urlCard.addView(uTitle);
        urlCard.addView(spacer(4));
        urlCard.addView(label(
            "Provide a poster URL pattern from an external service. If a placeholder has no value for a given title, the original poster is used instead.",
            11, false, textSecondary));
        urlCard.addView(spacer(8));
        android.widget.EditText urlInput = new android.widget.EditText(this);
        urlInput.setText(libraryStore.getCustomPosterUrl());
        urlInput.setHint("https://example.com/poster?id={id}&id_type={id_type}&type={type}");
        urlInput.setTextColor(textPrimary);
        urlInput.setHintTextColor(textSecondary);
        urlInput.setTextSize(11.5f);
        urlInput.setTypeface(Typeface.MONOSPACE);
        urlInput.setMinLines(2);
        urlInput.setGravity(Gravity.TOP | Gravity.START);
        urlInput.setPadding(dp(10), dp(8), dp(10), dp(8));
        urlInput.setBackground(roundedBg(bgColor, 11, dividerColor, 1));
        urlCard.addView(urlInput, new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        urlCard.addView(spacer(8));
        Button saveUrlBtn = primaryRoundedButton("Save");
        saveUrlBtn.setOnClickListener(v -> {
            String val = urlInput.getText().toString().trim();
            if (!val.isEmpty() && !val.startsWith("http://") && !val.startsWith("https://")) {
                Toast.makeText(this, "URL must start with http:// or https://", Toast.LENGTH_SHORT).show();
                return;
            }
            libraryStore.setCustomPosterUrl(val);
            Toast.makeText(this, val.isEmpty() ? "Cleared custom poster source" : "Custom poster source saved",
                Toast.LENGTH_SHORT).show();
        });
        LinearLayout.LayoutParams sUrlLp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, dp(36));
        urlCard.addView(saveUrlBtn, sUrlLp);
        LinearLayout.LayoutParams c2Lp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        c2Lp.bottomMargin = dp(12);
        bodyContainer.addView(urlCard, c2Lp);

        // CARD 3: CARD DEPTH EFFECT
        LinearLayout depthCard = settingsCard();
        LinearLayout dHead = new LinearLayout(this);
        dHead.setOrientation(LinearLayout.HORIZONTAL);
        dHead.setGravity(Gravity.TOP);
        LinearLayout dHeadLeft = new LinearLayout(this);
        dHeadLeft.setOrientation(LinearLayout.VERTICAL);
        TextView dTitle = label("CARD DEPTH EFFECT", 11, true, textSecondary);
        dTitle.setLetterSpacing(0.06f);
        dHeadLeft.addView(dTitle);
        dHeadLeft.addView(spacer(2));
        dHeadLeft.addView(label("Adds a lit top edge and a soft sheen to image cards for a subtle sense of depth.",
            11, false, textSecondary));
        dHead.addView(dHeadLeft, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView resetDepthBtn = label("Reset to Default", 11, true, accentColor);
        resetDepthBtn.setPadding(dp(8), dp(2), 0, dp(4));
        resetDepthBtn.setOnClickListener(v -> {
            libraryStore.setDepthEnabled(true);
            libraryStore.setDepthEdgeGlow("subtle");
            libraryStore.setDepthTopSheen("soft");
            libraryStore.setDepthEdgeCoverage("half");
            libraryStore.setDepthApplyPosters(true);
            libraryStore.setDepthApplyCW(true);
            libraryStore.setDepthApplyEpisodes(true);
            libraryStore.setDepthApplyCast(true);
            libraryStore.setDepthApplyTrailers(true);
            Toast.makeText(this, "Card Depth Effect reset", Toast.LENGTH_SHORT).show();
            renderActiveTab();
        });
        dHead.addView(resetDepthBtn);
        depthCard.addView(dHead);
        depthCard.addView(spacer(6));
        depthCard.addView(toggleRow("Enable depth effect", "",
            depthEnabled, v -> { libraryStore.setDepthEnabled(v); renderActiveTab(); }));

        LinearLayout nested = new LinearLayout(this);
        nested.setOrientation(LinearLayout.VERTICAL);
        if (!depthEnabled) nested.setAlpha(0.4f);

        nested.addView(spacer(8));
        nested.addView(label("Edge glow (" + libraryStore.getDepthEdgeGlowLabel() + ")", 12, true, textPrimary));
        nested.addView(spacer(6));
        nested.addView(buildCardOptionGrid(
            new String[][]{{"subtle", "Subtle"}, {"balanced", "Balanced"}, {"bold", "Bold"}},
            libraryStore.getDepthEdgeGlow(),
            val -> { if (depthEnabled) { libraryStore.setDepthEdgeGlow(val); renderActiveTab(); } }
        ));

        nested.addView(spacer(10));
        nested.addView(label("Top sheen (" + libraryStore.getDepthTopSheenLabel() + ")", 12, true, textPrimary));
        nested.addView(spacer(6));
        nested.addView(buildCardOptionGrid(
            new String[][]{{"off", "Off"}, {"soft", "Soft"}, {"bright", "Bright"}},
            libraryStore.getDepthTopSheen(),
            val -> { if (depthEnabled) { libraryStore.setDepthTopSheen(val); renderActiveTab(); } }
        ));

        nested.addView(spacer(10));
        nested.addView(label("Edge coverage (" + libraryStore.getDepthEdgeCoverageLabel() + ")", 12, true, textPrimary));
        nested.addView(spacer(6));
        nested.addView(buildCardOptionGrid(
            new String[][]{{"top", "Top only"}, {"half", "Half"}, {"full", "Full outline"}},
            libraryStore.getDepthEdgeCoverage(),
            val -> { if (depthEnabled) { libraryStore.setDepthEdgeCoverage(val); renderActiveTab(); } }
        ));

        nested.addView(spacer(10));
        nested.addView(divider());
        nested.addView(spacer(8));
        TextView applyLbl = label("APPLY TO", 11, true, textSecondary);
        applyLbl.setLetterSpacing(0.06f);
        nested.addView(applyLbl);
        nested.addView(spacer(4));
        nested.addView(toggleRow("Posters", "", libraryStore.getDepthApplyPosters(),
            v -> { if (depthEnabled) libraryStore.setDepthApplyPosters(v); }));
        nested.addView(toggleRow("Continue Watching", "", libraryStore.getDepthApplyCW(),
            v -> { if (depthEnabled) libraryStore.setDepthApplyCW(v); }));
        nested.addView(toggleRow("Episode cards", "", libraryStore.getDepthApplyEpisodes(),
            v -> { if (depthEnabled) libraryStore.setDepthApplyEpisodes(v); }));
        nested.addView(toggleRow("Cast", "", libraryStore.getDepthApplyCast(),
            v -> { if (depthEnabled) libraryStore.setDepthApplyCast(v); }));
        nested.addView(toggleRow("Trailers", "", libraryStore.getDepthApplyTrailers(),
            v -> { if (depthEnabled) libraryStore.setDepthApplyTrailers(v); }));

        depthCard.addView(nested);
        bodyContainer.addView(depthCard);
    }

    private LinearLayout buildCardOptionGrid(String[][] options, String current, StringCallback onSelect) {
        LinearLayout wrap = new LinearLayout(this);
        wrap.setOrientation(LinearLayout.VERTICAL);
        int tintFill = Color.argb(30, Color.red(accentColor), Color.green(accentColor), Color.blue(accentColor));
        for (int start = 0; start < options.length; start += 3) {
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            for (int col = 0; col < 3; col++) {
                int idx = start + col;
                if (idx < options.length) {
                    final String optId = options[idx][0];
                    boolean active = optId.equals(current);
                    TextView tv = new TextView(this);
                    tv.setText(options[idx][1]);
                    tv.setTextSize(12f);
                    tv.setTypeface(resolveTypeface(active, false));
                    tv.setTextColor(active ? accentColor : textPrimary);
                    tv.setGravity(Gravity.CENTER);
                    tv.setSingleLine(true);
                    tv.setEllipsize(TextUtils.TruncateAt.END);
                    tv.setBackground(roundedBg(active ? tintFill : bgColor, 10, active ? accentColor : dividerColor, 1));
                    tv.setOnClickListener(v -> {
                        if (!optId.equals(current)) onSelect.onSelect(optId);
                    });
                    LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(0, dp(36), 1f);
                    if (col < 2) blp.rightMargin = dp(8);
                    row.addView(tv, blp);
                } else {
                    LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(0, dp(36), 1f);
                    if (col < 2) slp.rightMargin = dp(8);
                    row.addView(new View(this), slp);
                }
            }
            LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            if (start + 3 < options.length) rlp.bottomMargin = dp(8);
            wrap.addView(row, rlp);
        }
        return wrap;
    }

    /** Two ways into the same switches: one list of every row, or rows grouped by add-on. */
    private void renderRowEditor() {
        rowEditorSlot = new LinearLayout(this);
        rowEditorSlot.setOrientation(LinearLayout.VERTICAL);
        bodyContainer.addView(rowEditorSlot);
        fillRowSection();
    }

    private void fillRowSection() {
        LinearLayout slot = rowEditorSlot;
        if (slot == null) return;
        slot.removeAllViews();
        if (selectBar != null) selectBar.setVisibility(View.GONE);
        List<HomeRow> rows = homeRows();

        slot.addView(sectionHeader("Rows"));
        slot.addView(segmentedRow(
            new String[][]{{"all", "All rows"}, {"source", "By add-on"}},
            rowTab,
            val -> {
                rowTab = val;
                selectedRows = null;
                fillRowSection();
            }
        ));
        slot.addView(spacer(8));
        TextView legend = label("source".equals(rowTab)
            ? "Home shows a row on the Home screen. Catalog shows it in the add-on's own catalog."
            : "The switch shows a row on Home. Long-press a row title there for quick options.",
            11, false, textSecondary);
        legend.setPadding(dp(2), 0, dp(2), dp(10));
        slot.addView(legend);

        if ("source".equals(rowTab)) fillSourceGroups(slot, rows);
        else fillAllRows(slot, rows);
        fillRowTools(slot);
        if (selectedRows != null) slot.addView(spacer(150)); // room to scroll clear of the panel
    }

    private void fillAllRows(LinearLayout slot, List<HomeRow> rows) {
        boolean selecting = selectedRows != null;
        String qLower = rowSearchQuery != null ? rowSearchQuery.trim().toLowerCase(Locale.US) : "";
        List<HomeRow> filtered = new ArrayList<>();
        int visibleCount = 0;
        for (HomeRow r : rows) {
            if (shownOnHome(r)) visibleCount++;
            if (qLower.isEmpty()
                || r.title.toLowerCase(Locale.US).contains(qLower)
                || r.subtitle.toLowerCase(Locale.US).contains(qLower)
                || (r.addonTag != null && r.addonTag.toLowerCase(Locale.US).contains(qLower))) {
                filtered.add(r);
            }
        }

        // Live search input
        android.widget.EditText searchBox = new android.widget.EditText(this);
        searchBox.setHint("Search rows or add-ons...");
        searchBox.setText(rowSearchQuery);
        searchBox.setSingleLine(true);
        searchBox.setTextColor(textPrimary);
        searchBox.setHintTextColor(textSecondary);
        searchBox.setTextSize(12.5f);
        searchBox.setPadding(dp(12), dp(8), dp(12), dp(8));
        searchBox.setBackground(roundedBg(surfaceColor, 12, dividerColor, 1));
        searchBox.setSelection(searchBox.getText().length());
        searchBox.addTextChangedListener(new android.text.TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}
            @Override public void afterTextChanged(android.text.Editable s) {
                String next = s != null ? s.toString() : "";
                if (!next.equals(rowSearchQuery)) {
                    rowSearchQuery = next;
                    fillRowSection();
                }
            }
        });
        LinearLayout.LayoutParams sLp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, dp(40));
        sLp.bottomMargin = dp(8);
        slot.addView(searchBox, sLp);

        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.addView(label(rows.size() + " rows (" + visibleCount + " shown)", 13, true, textPrimary),
            new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        if (!rows.isEmpty() && !selecting) {
            if (selectBar != null) {
                Button select = flatButton("Select", accentColor);
                select.setTextSize(11f);
                select.setOnClickListener(v -> {
                    selectedRows = new HashSet<>();
                    fillRowSection();
                });
                head.addView(select);
            }
            for (boolean show : new boolean[]{true, false}) {
                Button all = flatButton(show ? "Show all" : "Hide all", show ? accentColor : textSecondary);
                all.setTextSize(11f);
                all.setOnClickListener(v -> {
                    List<String> keys = new ArrayList<>();
                    List<String> tags = new ArrayList<>();
                    for (HomeRow r : homeRows()) {
                        keys.add(r.key);
                        tags.add(r.addonTag);
                    }
                    libraryStore.setManyCatalogsHidden(keys, !show);
                    if (show) libraryStore.setSwitchedOff(LibraryStore.ADDONS_OFF_HOME, tags, false);
                    resetHero();
                    fillRowSection();
                });
                head.addView(all);
            }
        }
        slot.addView(head);
        if (!selecting) {
            TextView hint = label(qLower.isEmpty()
                ? "Drag ≡ to reorder, or tap a row number to jump to a position."
                : "Clear search to drag and reorder rows.",
                11, false, textSecondary);
            hint.setPadding(0, 0, 0, dp(8));
            slot.addView(hint);
        }

        LinearLayout card = new LinearLayout(this); // the list; every row is its own card
        card.setOrientation(LinearLayout.VERTICAL);
        if (filtered.isEmpty()) {
            card.addView(label(qLower.isEmpty()
                ? "No rows yet. Add an addon in Settings → CloudStream first."
                : "No rows match \"" + rowSearchQuery + "\".",
                12, false, textSecondary));
        } else {
            fillRowEditor(card, filtered);
        }
        slot.addView(card);
        if (selecting) fillSelectBar(rows);
    }

    private void fillRowEditor(LinearLayout card, List<HomeRow> rows) {
        card.removeAllViews();
        draggingRow = false;
        boolean selecting = selectedRows != null;
        for (int i = 0; i < rows.size(); i++) {
            HomeRow item = rows.get(i);
            boolean picked = selecting && selectedRows.contains(item.key);
            boolean focused = item.key.equals(focusRowKey);
            LinearLayout row = rowCard();
            if (picked || focused) row.setBackground(roundedBg(surfaceColor, 14, accentColor, 2));

            LinearLayout top = new LinearLayout(this);
            top.setGravity(Gravity.CENTER_VERTICAL);
            if (selecting) {
                TextView box = label(picked ? "☑" : "☐", 20, false, picked ? accentColor : textSecondary);
                box.setGravity(Gravity.CENTER);
                top.addView(box, new LinearLayout.LayoutParams(dp(34), dp(44)));
                row.setContentDescription((picked ? "Selected: " : "Not selected: ") + item.title);
                row.setOnClickListener(v -> {
                    if (!selectedRows.remove(item.key)) selectedRows.add(item.key);
                    fillRowSection();
                });
            } else {
                boolean filtering = rowSearchQuery != null && !rowSearchQuery.trim().isEmpty();
                TextView handle = label("≡", 20, false, textSecondary);
                handle.setGravity(Gravity.CENTER);
                handle.setAlpha(filtering ? 0.3f : 1f);
                handle.setContentDescription("Drag to move " + item.title);
                if (!filtering) {
                    attachRowDrag(handle, row, card, (a, b) -> moveRow(card, rows, a, b));
                }
                top.addView(handle, new LinearLayout.LayoutParams(dp(34), dp(44)));

                TextView number = label(String.valueOf(i + 1), 12, true, textPrimary);
                number.setGravity(Gravity.CENTER);
                number.setBackground(roundedBg(surface2Color, 999, 0, 0));
                number.setContentDescription("Change position of " + item.title);
                number.setOnClickListener(v -> askRowPosition(card, rows, rows.indexOf(item)));
                top.addView(number, new LinearLayout.LayoutParams(dp(28), dp(28)));
            }
            top.addView(rowTexts(item.title, item.subtitle),
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            addHomeSwitch(top, item, !selecting);
            if (!selecting) {
                TextView delete = label("✕", 14, false, textSecondary);
                delete.setGravity(Gravity.CENTER);
                delete.setContentDescription("Delete " + item.title);
                delete.setOnClickListener(v -> confirmDeleteRow(item));
                if (CONTINUE_ROW.equals(item.key)) delete.setVisibility(View.INVISIBLE);
                top.addView(delete, new LinearLayout.LayoutParams(dp(36), dp(44)));
            }
            row.addView(top);
            card.addView(row, rowCardParams());

            if (focused) {
                focusRowKey = null;
                mainScroll.postDelayed(() -> {
                    if (!row.isAttachedToWindow()) return;
                    int[] at = new int[2];
                    int[] frame = new int[2];
                    row.getLocationOnScreen(at);
                    mainScroll.getLocationOnScreen(frame);
                    mainScroll.smoothScrollBy(0, at[1] - frame[1] - dp(96));
                }, 120L);
            }
        }
    }

    /** The one toggle of the All rows list. Faded while the whole add-on is off on Home. */
    private void addHomeSwitch(LinearLayout row, HomeRow item, boolean enabled) {
        FrameLayout cell = new FrameLayout(this);
        FrameLayout sw = buildSwitch(!libraryStore.isCatalogHidden(item.key));
        cell.addView(sw, new FrameLayout.LayoutParams(dp(44), dp(26), Gravity.CENTER));
        boolean overruled = libraryStore.isSwitchedOff(LibraryStore.ADDONS_OFF_HOME, item.addonTag);
        if (overruled) sw.setAlpha(0.4f);
        cell.setContentDescription("Show " + item.title + " on Home");
        if (enabled) {
            cell.setOnClickListener(v -> {
                boolean next = !Boolean.TRUE.equals(sw.getTag());
                setSwitchChecked(sw, next);
                libraryStore.setCatalogHidden(item.key, !next);
                resetHero();
                if (overruled && next) {
                    Toast.makeText(this, "Its add-on is turned off. Turn it on under By add-on.",
                        Toast.LENGTH_SHORT).show();
                }
            });
        }
        row.addView(cell, new LinearLayout.LayoutParams(dp(48), dp(44)));
    }

    private LinearLayout rowCard() {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(10), dp(8), dp(10), dp(10));
        card.setBackground(roundedBg(surfaceColor, 14, dividerColor, 1));
        return card;
    }

    private LinearLayout.LayoutParams rowCardParams() {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(0, 0, 0, dp(8));
        return lp;
    }

    private LinearLayout rowTexts(String titleText, String subText) {
        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);
        texts.setPadding(dp(10), dp(2), dp(4), dp(2));
        TextView title = label(titleText, 14, true, textPrimary);
        title.setMaxLines(2);
        title.setEllipsize(TextUtils.TruncateAt.END);
        texts.addView(title);
        TextView sub = label(subText, 11, false, textSecondary);
        sub.setSingleLine(true);
        sub.setEllipsize(TextUtils.TruncateAt.END);
        texts.addView(sub);
        return texts;
    }

    /** The "Home" and "Catalog" chips of one row. A faded one is overruled by its add-on. */
    private void addRowChips(LinearLayout parent, HomeRow item, boolean enabled, Runnable after) {
        LinearLayout line = chipLine();
        addChip(line, "Home", item.title, !libraryStore.isCatalogHidden(item.key),
            libraryStore.isSwitchedOff(LibraryStore.ADDONS_OFF_HOME, item.addonTag), enabled, on -> {
                libraryStore.setCatalogHidden(item.key, !on);
                resetHero();
                if (after != null) after.run();
            });
        // Only rows that belong to a loaded add-on have a catalog
        if (hasSourceNamed(item.addonTag)) {
            addChip(line, "Catalog", item.title,
                !libraryStore.isSwitchedOff(LibraryStore.ROWS_OFF_SOURCE, item.key),
                libraryStore.isSwitchedOff(LibraryStore.ADDONS_OFF_SOURCE, item.addonTag), enabled, on -> {
                    libraryStore.setSwitchedOff(LibraryStore.ROWS_OFF_SOURCE, Collections.singletonList(item.key), !on);
                    resetHero();
                    if (after != null) after.run();
                });
        } else {
            line.addView(new View(this), chipParams());
        }
        parent.addView(line);
    }

    private LinearLayout chipLine() {
        LinearLayout line = new LinearLayout(this);
        line.setPadding(0, dp(8), 0, 0);
        return line;
    }

    private LinearLayout.LayoutParams chipParams() {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(36), 1f);
        lp.setMargins(dp(3), 0, dp(3), 0);
        return lp;
    }

    private void addChip(LinearLayout line, String name, String of, boolean checked, boolean overruled,
                         boolean enabled, BoolCallback onChange) {
        TextView chip = label("", 12, true, textPrimary);
        chip.setGravity(Gravity.CENTER);
        styleChip(chip, name, of, checked, overruled);
        if (enabled) {
            chip.setOnClickListener(v -> {
                boolean next = !Boolean.TRUE.equals(chip.getTag());
                styleChip(chip, name, of, next, overruled);
                onChange.onToggle(next);
                if (overruled && next) {
                    Toast.makeText(this, "Its add-on is turned off. Turn it on under By add-on.",
                        Toast.LENGTH_SHORT).show();
                }
            });
        }
        line.addView(chip, chipParams());
    }

    private void styleChip(TextView chip, String name, String of, boolean on, boolean overruled) {
        chip.setTag(on);
        chip.setText(on ? "✓  " + name : name);
        chip.setTextColor(on ? textPrimary : textSecondary);
        int tint = Color.argb(48, Color.red(accentColor), Color.green(accentColor), Color.blue(accentColor));
        chip.setBackground(roundedBg(on ? tint : Color.TRANSPARENT, 999, on ? accentColor : dividerColor, 1));
        chip.setAlpha(overruled ? 0.4f : 1f);
        chip.setContentDescription(of + ", " + name + (on ? ": on" : ": off"));
    }

    private void fillSourceGroups(LinearLayout slot, List<HomeRow> rows) {
        List<HomeRow> left = new ArrayList<>(rows);
        for (HomeRow r : rows) {
            if (CONTINUE_ROW.equals(r.key)) {
                left.remove(r);
                addGroupedRow(slot, r, r.subtitle, 0);
            }
        }
        Set<String> done = new HashSet<>();
        for (LoadedAddon addon : addons) {
            String tag = addonTag(addon.manifestUrl);
            if (!done.add(tag)) continue;
            List<HomeRow> own = new ArrayList<>();
            for (HomeRow r : left) if (tag.equals(r.addonTag)) own.add(r);
            if (own.isEmpty()) continue;
            left.removeAll(own);
            addSourceGroup(slot, tag, addon.name, own, true);
        }
        if (!left.isEmpty()) addSourceGroup(slot, "", "Imported collections", left, false);
    }

    /** A collapsible add-on header with its two switches and, when open, one card per row. */
    private void addSourceGroup(LinearLayout slot, String tag, String name, List<HomeRow> own, boolean isAddon) {
        boolean open = openSources.contains(tag);
        int onHome = 0;
        int inCatalog = 0;
        for (HomeRow r : own) {
            if (shownOnHome(r)) onHome++;
            if (shownInSource(r)) inCatalog++;
        }
        LinearLayout card = rowCard();
        card.setOrientation(LinearLayout.HORIZONTAL);
        card.setGravity(Gravity.CENTER_VERTICAL);

        LinearLayout tap = new LinearLayout(this);
        tap.setGravity(Gravity.CENTER_VERTICAL);
        TextView arrow = label("›", 22, false, textSecondary);
        arrow.setGravity(Gravity.CENTER);
        arrow.setIncludeFontPadding(false);
        arrow.setRotation(open ? 90f : 0f);
        tap.addView(arrow, new LinearLayout.LayoutParams(dp(24), dp(44)));
        tap.addView(rowTexts(name, onHome + "/" + own.size() + " Home"
                + (isAddon ? " · " + inCatalog + "/" + own.size() + " Catalog" : "")),
            new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        tap.setContentDescription((open ? "Collapse " : "Expand ") + name);
        tap.setOnClickListener(v -> {
            if (!openSources.remove(tag)) openSources.add(tag);
            fillRowSection();
        });
        card.addView(tap, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        if (isAddon) {
            addCaptionedSwitch(card, "Home", "All of " + name,
                !libraryStore.isSwitchedOff(LibraryStore.ADDONS_OFF_HOME, tag), false, on -> {
                    libraryStore.setSwitchedOff(LibraryStore.ADDONS_OFF_HOME, Collections.singletonList(tag), !on);
                    resetHero();
                    fillRowSection();
                });
            addCaptionedSwitch(card, "Catalog", "All of " + name,
                !libraryStore.isSwitchedOff(LibraryStore.ADDONS_OFF_SOURCE, tag), false, on -> {
                    libraryStore.setSwitchedOff(LibraryStore.ADDONS_OFF_SOURCE, Collections.singletonList(tag), !on);
                    resetHero();
                    fillRowSection();
                });
        }
        slot.addView(card, rowCardParams());
        if (!open) return;

        for (HomeRow item : own) {
            // The add-on's name is already in the header, so only say what else the row is
            String kind = item.subtitle.startsWith("Collection") ? item.subtitle : "";
            addGroupedRow(slot, item, kind, 16);
        }
    }

    /** A row card in the By add-on tab: the same card as All rows, with both switches. */
    private void addGroupedRow(LinearLayout slot, HomeRow item, String subtitle, int indentDp) {
        LinearLayout card = rowCard();
        card.setOrientation(LinearLayout.HORIZONTAL);
        card.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout texts = rowTexts(item.title, subtitle);
        if (subtitle.isEmpty()) texts.getChildAt(1).setVisibility(View.GONE);
        card.addView(texts, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        addCaptionedSwitch(card, "Home", item.title, !libraryStore.isCatalogHidden(item.key),
            libraryStore.isSwitchedOff(LibraryStore.ADDONS_OFF_HOME, item.addonTag), on -> {
                libraryStore.setCatalogHidden(item.key, !on);
                resetHero();
                fillRowSection();
            });
        if (hasSourceNamed(item.addonTag)) {
            addCaptionedSwitch(card, "Catalog", item.title,
                !libraryStore.isSwitchedOff(LibraryStore.ROWS_OFF_SOURCE, item.key),
                libraryStore.isSwitchedOff(LibraryStore.ADDONS_OFF_SOURCE, item.addonTag), on -> {
                    libraryStore.setSwitchedOff(LibraryStore.ROWS_OFF_SOURCE, Collections.singletonList(item.key), !on);
                    resetHero();
                    fillRowSection();
                });
        } else {
            card.addView(new View(this), new LinearLayout.LayoutParams(dp(56), 1));
        }
        LinearLayout.LayoutParams lp = rowCardParams();
        lp.setMargins(dp(indentDp), 0, 0, dp(8));
        slot.addView(card, lp);
    }

    /** A switch with its name underneath, faded while the whole add-on overrules it. */
    private void addCaptionedSwitch(LinearLayout row, String name, String of, boolean checked,
                                    boolean overruled, BoolCallback onChange) {
        LinearLayout cell = new LinearLayout(this);
        cell.setOrientation(LinearLayout.VERTICAL);
        cell.setGravity(Gravity.CENTER_HORIZONTAL);
        cell.setPadding(0, dp(4), 0, dp(2));
        FrameLayout sw = buildSwitch(checked);
        cell.addView(sw, new LinearLayout.LayoutParams(dp(44), dp(26)));
        TextView caption = label(name, 10, false, textSecondary);
        caption.setPadding(0, dp(3), 0, 0);
        cell.addView(caption);
        if (overruled) cell.setAlpha(0.4f);
        cell.setContentDescription(of + ", " + name + (checked ? ": on" : ": off"));
        cell.setOnClickListener(v -> {
            boolean next = !Boolean.TRUE.equals(sw.getTag());
            setSwitchChecked(sw, next);
            onChange.onToggle(next);
            if (overruled && next) {
                Toast.makeText(this, "Its add-on is turned off. Turn on the add-on's switch first.",
                    Toast.LENGTH_SHORT).show();
            }
        });
        row.addView(cell, new LinearLayout.LayoutParams(dp(56), ViewGroup.LayoutParams.WRAP_CONTENT));
    }

    /** Opened by long-pressing a row title on Home. */
    private void showRowSheet(HomeRow item) {
        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(dp(16), dp(16), dp(16), dp(8));
        body.setBackground(roundedBg(surfaceColor, 20, dividerColor, 1));
        body.addView(rowTexts(item.title, item.subtitle));
        final boolean[] changed = {false};
        addRowChips(body, item, true, () -> changed[0] = true);
        AlertDialog dialog = new AlertDialog.Builder(this).setView(body).create();
        Button all = flatButton("All row settings", accentColor);
        all.setOnClickListener(v -> {
            dialog.dismiss();
            rowTab = "all";
            focusRowKey = item.key;
            switchTab("settings");
            openSettingsPage("home");
        });
        LinearLayout.LayoutParams allLp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, dp(44));
        allLp.setMargins(0, dp(8), 0, 0);
        body.addView(all, allLp);
        dialog.setOnDismissListener(d -> {
            if (changed[0] && "home".equals(activeTab)) renderActiveTab();
        });
        if (dialog.getWindow() != null) {
            dialog.getWindow().setBackgroundDrawable(
                new android.graphics.drawable.ColorDrawable(Color.TRANSPARENT));
        }
        dialog.show();
    }

    /** The floating panel that acts on every selected row at once. */
    private void fillSelectBar(List<HomeRow> rows) {
        if (selectBar == null) return;
        selectBar.removeAllViews();

        LinearLayout top = new LinearLayout(this);
        top.setGravity(Gravity.CENTER_VERTICAL);
        top.addView(label(selectedRows.size() + " selected", 13, true, textPrimary),
            new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        boolean everything = selectedRows.size() >= rows.size();
        Button all = flatButton(everything ? "Select none" : "Select all", accentColor);
        all.setOnClickListener(v -> {
            selectedRows.clear();
            if (!everything) for (HomeRow r : rows) selectedRows.add(r.key);
            fillRowSection();
        });
        top.addView(all);
        Button done = flatButton("Done", textSecondary);
        done.setOnClickListener(v -> {
            selectedRows = null;
            fillRowSection();
        });
        top.addView(done);
        selectBar.addView(top);

        String[][] actions = {{"Home on", "Home off"}, {"Move to top", "Move to bottom"}};
        for (String[] line : actions) {
            LinearLayout buttons = new LinearLayout(this);
            for (String action : line) {
                Button b = outlineButton(action);
                b.setTextSize(11f);
                b.setOnClickListener(v -> applyToSelected(action));
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(36), 1f);
                lp.setMargins(dp(3), dp(6), dp(3), 0);
                buttons.addView(b, lp);
            }
            selectBar.addView(buttons);
        }
        selectBar.setVisibility(View.VISIBLE);
    }

    private void applyToSelected(String action) {
        if (selectedRows == null) return;
        List<HomeRow> rows = homeRows();
        List<HomeRow> picked = new ArrayList<>();
        List<HomeRow> others = new ArrayList<>();
        for (HomeRow r : rows) (selectedRows.contains(r.key) ? picked : others).add(r);
        if (picked.isEmpty()) {
            Toast.makeText(this, "Select some rows first.", Toast.LENGTH_SHORT).show();
            return;
        }
        List<String> keys = new ArrayList<>();
        for (HomeRow r : picked) keys.add(r.key);

        if (action.startsWith("Home")) {
            boolean on = action.endsWith(" on");
            libraryStore.setManyCatalogsHidden(keys, !on);
            boolean overruled = false;
            for (HomeRow r : picked) {
                overruled |= libraryStore.isSwitchedOff(LibraryStore.ADDONS_OFF_HOME, r.addonTag);
            }
            if (on && overruled) {
                Toast.makeText(this, "Some stay hidden: their add-on is turned off under By add-on.",
                    Toast.LENGTH_LONG).show();
            }
        } else {
            // The picked rows keep their order among themselves
            List<HomeRow> ordered = new ArrayList<>(action.endsWith("top") ? picked : others);
            ordered.addAll(action.endsWith("top") ? others : picked);
            List<String> order = new ArrayList<>();
            for (HomeRow r : ordered) order.add(r.key);
            libraryStore.setHomeOrder(HomeRowOrder.merge(libraryStore.getHomeOrder(), order));
        }
        resetHero();
        fillRowSection();
    }

    private void fillRowTools(LinearLayout slot) {
        slot.addView(spacer(10));
        LinearLayout buttons = new LinearLayout(this);
        buttons.setOrientation(LinearLayout.HORIZONTAL);
        Button importBtn = primaryRoundedButton("+ Import collections");
        importBtn.setOnClickListener(v -> showImportCollectionsDialog());
        buttons.addView(importBtn, marginRight(36, 8));
        Button refresh = outlineButton("↻ Refresh");
        refresh.setOnClickListener(v -> forceRefresh());
        buttons.addView(refresh, marginRight(36, 8));
        Button resetBtn = outlineButton("Reset");
        resetBtn.setOnClickListener(v -> new AlertDialog.Builder(this)
            .setTitle("Reset row order?")
            .setMessage("Restores all rows and visibility switches back to their original default order.")
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Reset", (d, w) -> {
                libraryStore.setHomeOrder(new ArrayList<>());
                libraryStore.restoreAllRemovedRows();
                List<String> keys = new ArrayList<>();
                List<String> tags = new ArrayList<>();
                for (HomeRow r : homeRows()) {
                    keys.add(r.key);
                    tags.add(r.addonTag);
                }
                libraryStore.setManyCatalogsHidden(keys, false);
                libraryStore.setSwitchedOff(LibraryStore.ADDONS_OFF_HOME, tags, false);
                resetHero();
                Toast.makeText(this, "Row order reset to default", Toast.LENGTH_SHORT).show();
                renderActiveTab();
            }).show());
        buttons.addView(resetBtn, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(36)));
        slot.addView(buttons);

        int removedCount = libraryStore.getRemovedRowsCount();
        boolean hasCustomOrder = !libraryStore.getHomeOrder().isEmpty();
        if (removedCount > 0 || hasCustomOrder) {
            slot.addView(spacer(8));
            LinearLayout rowMaintenance = new LinearLayout(this);
            rowMaintenance.setOrientation(LinearLayout.HORIZONTAL);
            if (hasCustomOrder) {
                Button resetOrderBtn = outlineButton("Reset row order");
                resetOrderBtn.setOnClickListener(v -> {
                    libraryStore.setHomeOrder(new ArrayList<>());
                    resetHero();
                    Toast.makeText(this, "Home row order reset.", Toast.LENGTH_SHORT).show();
                    renderActiveTab();
                });
                rowMaintenance.addView(resetOrderBtn, marginRight(36, removedCount > 0 ? 8 : 0));
            }
            if (removedCount > 0) {
                Button restoreBtn = outlineButton("Restore deleted (" + removedCount + ")");
                restoreBtn.setOnClickListener(v -> {
                    libraryStore.restoreAllRemovedRows();
                    resetHero();
                    Toast.makeText(this, "Deleted Home rows restored.", Toast.LENGTH_SHORT).show();
                    renderActiveTab();
                });
                rowMaintenance.addView(restoreBtn, marginRight(36, 0));
            }
            slot.addView(rowMaintenance);
        }
    }

    private void resetHero() {
        heroItems.clear();
        heroIndex = 0;
    }

    private void moveRow(LinearLayout card, List<HomeRow> rows, int from, int to) {
        HomeRowOrder.move(rows, from, to);
        List<String> keys = new ArrayList<>();
        for (HomeRow r : rows) keys.add(r.key);
        libraryStore.setHomeOrder(HomeRowOrder.merge(libraryStore.getHomeOrder(), keys));
        resetHero();
        fillRowEditor(card, rows);
    }

    private void askRowPosition(LinearLayout card, List<HomeRow> rows, int from) {
        if (from < 0) return;
        EditText input = new EditText(this);
        input.setInputType(android.text.InputType.TYPE_CLASS_NUMBER);
        input.setText(String.valueOf(from + 1));
        input.setSelectAllOnFocus(true);
        input.setPadding(dp(16), dp(12), dp(16), dp(12));
        AlertDialog dialog = new AlertDialog.Builder(this)
            .setTitle("Move “" + rows.get(from).title + "” to (1–" + rows.size() + ")")
            .setView(input)
            .setPositiveButton("Move", (d, w) -> {
                try {
                    int position = Integer.parseInt(input.getText().toString().trim());
                    moveRow(card, rows, from, position - 1);
                } catch (NumberFormatException ignored) {}
            })
            .setNegativeButton("Cancel", null)
            .create();
        if (dialog.getWindow() != null) {
            dialog.getWindow().setSoftInputMode(
                android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE);
        }
        dialog.show();
        input.requestFocus();
    }

    /** Drag by the handle; the other rows make room and the page scrolls near its edges. */
    private void attachRowDrag(View handle, View row, LinearLayout card,
            java.util.function.BiConsumer<Integer, Integer> onMove) {
        final float[] startY = new float[1];
        final float[] lastY = new float[1];
        final int[] startScroll = new int[1];
        final int[] from = new int[1];
        final int[] to = new int[1];
        final android.graphics.drawable.Drawable[] rest = new android.graphics.drawable.Drawable[1];
        final Runnable follow = () -> {
            float dy = lastY[0] - startY[0] + mainScroll.getScrollY() - startScroll[0];
            row.setTranslationY(dy);
            float center = row.getTop() + row.getHeight() / 2f + dy;
            int target = 0;
            for (int i = 0; i < card.getChildCount(); i++) {
                View other = card.getChildAt(i);
                if (other == row) continue;
                if (other.getTop() + other.getHeight() / 2f < center) target++;
            }
            to[0] = target;
            for (int i = 0; i < card.getChildCount(); i++) {
                View other = card.getChildAt(i);
                if (other == row) continue;
                float shift = 0;
                float step = row.getHeight() + dp(8); // the gap between cards
                if (i > from[0] && i <= target) shift = -step;
                else if (i < from[0] && i >= target) shift = step;
                other.setTranslationY(shift);
            }
        };
        final Runnable autoScroll = new Runnable() {
            @Override
            public void run() {
                if (!draggingRow || !row.isAttachedToWindow()) return;
                int[] location = new int[2];
                mainScroll.getLocationOnScreen(location);
                int step = 0;
                float pulled = lastY[0] - startY[0]; // scroll only toward where the row is being pulled
                if (pulled < -dp(8) && lastY[0] < location[1] + dp(72)) step = -dp(9);
                else if (pulled > dp(8) && lastY[0] > location[1] + mainScroll.getHeight() - dp(72)) step = dp(9);
                if (step != 0) {
                    mainScroll.scrollBy(0, step);
                    follow.run();
                }
                main.postDelayed(this, 16L);
            }
        };
        handle.setOnTouchListener((v, event) -> {
            switch (event.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    if (draggingRow) return false;
                    draggingRow = true;
                    startY[0] = lastY[0] = event.getRawY();
                    startScroll[0] = mainScroll.getScrollY();
                    from[0] = to[0] = card.indexOfChild(row);
                    v.getParent().requestDisallowInterceptTouchEvent(true);
                    rest[0] = row.getBackground();
                    row.setBackground(roundedBg(surface2Color, 14, accentColor, 2));
                    row.setElevation(dp(6));
                    main.post(autoScroll);
                    return true;
                case MotionEvent.ACTION_MOVE:
                    lastY[0] = event.getRawY();
                    follow.run();
                    return true;
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    draggingRow = false;
                    main.removeCallbacks(autoScroll);
                    for (int i = 0; i < card.getChildCount(); i++) card.getChildAt(i).setTranslationY(0);
                    row.setBackground(rest[0]);
                    row.setElevation(0);
                    if (event.getActionMasked() == MotionEvent.ACTION_UP && to[0] != from[0]) {
                        onMove.accept(from[0], to[0]);
                    }
                    return true;
                default:
                    return false;
            }
        });
    }

    private void confirmDeleteRow(HomeRow item) {
        final boolean imported = item.group != null && "imported".equals(item.group.source);
        new AlertDialog.Builder(this)
            .setTitle("Delete “" + item.title + "”?")
            .setMessage(imported
                ? "This deletes the collection from the app. To get it back, import your collections file again."
                : "This deletes the row from Home. To get it back, remove the addon and add it again.")
            .setPositiveButton("Delete", (d, w) -> {
                if (imported) libraryStore.removeImportedCollectionGroup(item.group.id);
                else libraryStore.removeRow(item.addonTag, item.key);
                if (item.group != null) libraryStore.turnImportHintOff();
                resetHero();
                renderActiveTab();
            })
            .setNegativeButton("Cancel", null)
            .show();
    }

    /** Hashed so private addon URLs are not copied into plain preferences. */
    private String catalogKey(CatalogRef ref) {
        return Integer.toHexString((ref.addon.manifestUrl + "|" + ref.type + "|" + ref.id).hashCode());
    }

    private void renderLanguagePage() {
        bodyContainer.addView(sectionHeader("Default track languages"));
        LinearLayout langCard = settingsCard();
        langCard.setPadding(dp(12), dp(4), dp(12), dp(4));
        langCard.addView(settingsNavRow(
            "audio", "Audio language", "Default audio track",
            languageLabel(libraryStore.getAudioLang()), null,
            () -> pickLanguage("Audio language", false)
        ));
        langCard.addView(divider());
        langCard.addView(settingsNavRow(
            "captions", "Subtitle language", "Default subtitle track",
            languageLabel(libraryStore.getSubLang()), null,
            () -> pickLanguage("Subtitle language", true)
        ));
        bodyContainer.addView(langCard);

        bodyContainer.addView(sectionHeader("Subtitle style & preview"));
        LinearLayout subCard = settingsCard();

        // Live preview box
        int sizeIdx = libraryStore.getSubSizeIdx();
        int colorIdx = libraryStore.getSubColorIdx();
        boolean boldSub = libraryStore.getSubBold();
        boolean bgSub = libraryStore.getSubBackground();
        float[] spMap = {12f, 15f, 19f, 22f};
        int[] colorMap = {Color.WHITE, Color.parseColor("#FFE066"), Color.parseColor("#66E5FF")};

        FrameLayout previewBox = new FrameLayout(this);
        previewBox.setBackground(roundedBg(Color.parseColor("#111318"), 10, dividerColor, 1));
        previewBox.setPadding(dp(12), dp(18), dp(12), dp(18));
        TextView previewTv = new TextView(this);
        previewTv.setText("Sample subtitle line");
        previewTv.setTextSize(spMap[Math.max(0, Math.min(3, sizeIdx))]);
        previewTv.setTextColor(colorMap[Math.max(0, Math.min(2, colorIdx))]);
        previewTv.setTypeface(boldSub ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
        previewTv.setGravity(Gravity.CENTER);
        previewTv.setIncludeFontPadding(false);
        previewTv.setPadding(dp(10), dp(4), dp(10), dp(4));
        if (bgSub) previewTv.setBackground(roundedBg(Color.argb(190, 0, 0, 0), 6, 0, 0));
        previewBox.addView(previewTv, new FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER
        ));
        subCard.addView(previewBox);

        final Runnable refreshPreview = () -> {
            int sIdx = Math.max(0, Math.min(3, libraryStore.getSubSizeIdx()));
            int cIdx = Math.max(0, Math.min(2, libraryStore.getSubColorIdx()));
            boolean bSub = libraryStore.getSubBold();
            boolean gSub = libraryStore.getSubBackground();
            previewTv.setTextSize(spMap[sIdx]);
            previewTv.setTextColor(colorMap[cIdx]);
            previewTv.setTypeface(bSub ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
            previewTv.setBackground(gSub ? roundedBg(Color.argb(190, 0, 0, 0), 6, 0, 0) : null);
        };

        subCard.addView(spacer(10));
        subCard.addView(label("Size", 13, true, textPrimary));
        subCard.addView(spacer(6));
        subCard.addView(segmentedRow(
            new String[][]{{"0", "Small"}, {"1", "Normal"}, {"2", "Large"}, {"3", "XL"}},
            String.valueOf(sizeIdx),
            val -> { libraryStore.setSubSizeIdx(Integer.parseInt(val)); refreshPreview.run(); }));
        subCard.addView(spacer(10));
        subCard.addView(label("Color", 13, true, textPrimary));
        subCard.addView(spacer(6));
        subCard.addView(segmentedRow(
            new String[][]{{"0", "White"}, {"1", "Yellow"}, {"2", "Cyan"}},
            String.valueOf(colorIdx),
            val -> { libraryStore.setSubColorIdx(Integer.parseInt(val)); refreshPreview.run(); }));
        subCard.addView(spacer(6));
        subCard.addView(toggleRow("Bold text", "Heavier subtitle font",
            boldSub, v -> { libraryStore.setSubBold(v); refreshPreview.run(); }));
        subCard.addView(divider());
        subCard.addView(toggleRow("Background box", "Dark translucent backdrop behind text",
            bgSub, v -> { libraryStore.setSubBackground(v); refreshPreview.run(); }));
        bodyContainer.addView(subCard);
    }

    private String languageLabel(String code) {
        if (code.isEmpty()) return "Default";
        if ("off".equals(code)) return "Off";
        String name = java.util.Locale.forLanguageTag(code).getDisplayLanguage(java.util.Locale.ENGLISH);
        return name.isEmpty() ? code : name;
    }

    private void pickLanguage(String heading, boolean subtitles) {
        List<String> codes = new ArrayList<>();
        codes.add("");
        if (subtitles) codes.add("off");
        Collections.addAll(codes, "en", "bn", "hi", "ar", "tr", "ur", "ja", "ko", "es", "fr");
        CharSequence[] labels = new CharSequence[codes.size()];
        for (int i = 0; i < labels.length; i++) labels[i] = languageLabel(codes.get(i));
        new AlertDialog.Builder(this)
            .setTitle(heading)
            .setItems(labels, (d, idx) -> {
                if (subtitles) libraryStore.setSubLang(codes.get(idx));
                else libraryStore.setAudioLang(codes.get(idx));
                renderActiveTab();
            })
            .show();
    }

    private void renderPlaybackPage() {
        bodyContainer.addView(sectionHeader("Streams & Controls"));
        LinearLayout playCard = settingsCard();
        playCard.addView(label("Stream sorting", 13, true, textPrimary));
        playCard.addView(spacer(6));
        String currentSortPref = libraryStore.getStreamSort();
        if ("size".equals(currentSortPref)) currentSortPref = "smallest";
        playCard.addView(segmentedRow(
            new String[][]{
                {"recommended", "Best"}, {"quality", "Quality"}, {"smallest", "Smallest"},
                {"largest", "Largest"}, {"cached", "Instant"}, {"addon", "Addon"},
                {"priority", "Priority"}
            },
            currentSortPref,
            val -> libraryStore.setStreamSort(val)
        ));
        playCard.addView(spacer(10));
        playCard.addView(label("Double-tap seek step", 13, true, textPrimary));
        playCard.addView(spacer(6));
        playCard.addView(segmentedRow(
            new String[][]{{"5", "5s"}, {"10", "10s"}, {"15", "15s"}, {"30", "30s"}},
            String.valueOf(libraryStore.getDoubleTapSeekSec()),
            val -> libraryStore.setDoubleTapSeekSec(Integer.parseInt(val))
        ));
        playCard.addView(spacer(10));
        playCard.addView(label("Buffer preset", 13, true, textPrimary));
        playCard.addView(spacer(6));
        playCard.addView(segmentedRow(
            new String[][]{{"0", "Less data"}, {"1", "Balanced"}, {"2", "Fewer pauses"}},
            String.valueOf(libraryStore.getBufferMode()),
            val -> libraryStore.setBufferMode(Integer.parseInt(val))
        ));
        TextView note = label(
            "Less data saves mobile data. Fewer pauses buffers further ahead for smoother playback. Applies to the next video.",
            11, false, textSecondary
        );
        note.setPadding(0, dp(6), 0, 0);
        playCard.addView(note);
        playCard.addView(spacer(10));
        playCard.addView(divider());
        playCard.addView(spacer(10));
        playCard.addView(label("Default aspect ratio", 13, true, textPrimary));
        playCard.addView(spacer(6));
        playCard.addView(segmentedRow(
            new String[][]{{"0", "Fit"}, {"1", "Fill"}, {"2", "Stretch"}},
            String.valueOf(libraryStore.getAspectMode()),
            val -> libraryStore.setAspectMode(Integer.parseInt(val))
        ));
        playCard.addView(spacer(5));
        playCard.addView(label("Applies when opening a video. Can also be changed inside the player.", 11, false, textSecondary));
        bodyContainer.addView(playCard);

        bodyContainer.addView(sectionHeader("Behavior"));
        LinearLayout behCard = settingsCard();
        behCard.setPadding(dp(12), dp(4), dp(12), dp(4));
        behCard.addView(toggleRow("Auto-play next episode", "Show countdown banner before episode ends",
            libraryStore.getAutoplayNext(), v -> libraryStore.setAutoplayNext(v)));
        behCard.addView(divider());
        behCard.addView(toggleRow("Remember watch progress", "Sync Continue Watching resume times",
            libraryStore.getRememberProgress(), v -> libraryStore.setRememberProgress(v)));
        behCard.addView(divider());
        behCard.addView(toggleRow("Skip intro & outro button", "Asks IntroDB or AniSkip for times, sending the title's ID",
            libraryStore.getSkipIntro(), v -> libraryStore.setSkipIntro(v)));
        behCard.addView(divider());
        behCard.addView(toggleRow("Auto-open external player on error", "Launch VLC / MX / mpv if ExoPlayer fails",
            libraryStore.getAutoExternalOnError(), v -> libraryStore.setAutoExternalOnError(v)));
        behCard.addView(divider());
        behCard.addView(toggleRow("Wi-Fi only downloads", "Wait for Wi-Fi before downloading direct streams",
            libraryStore.getWifiOnlyDownloads(), v -> libraryStore.setWifiOnlyDownloads(v)));
        bodyContainer.addView(behCard);

        // Instant Play section: let users skip the details page under their own rules
        bodyContainer.addView(sectionHeader("Instant Play (Skip Details)"));
        LinearLayout instantCard = settingsCard();
        instantCard.setPadding(dp(12), dp(6), dp(12), dp(10));
        instantCard.addView(toggleRow(
            "Tap to play instantly",
            "Skip details & source list and launch the first matching stream",
            libraryStore.getInstantPlayEnabled(),
            v -> libraryStore.setInstantPlayEnabled(v)
        ));
        instantCard.addView(spacer(6));
        instantCard.addView(divider());
        instantCard.addView(spacer(8));

        instantCard.addView(label("When to apply", 13, true, textPrimary));
        instantCard.addView(spacer(6));
        instantCard.addView(segmentedRow(
            new String[][]{{"continue", "Continue"}, {"movies", "Movies + CW"}, {"all", "Everything"}},
            libraryStore.getInstantPlayScope(),
            val -> libraryStore.setInstantPlayScope(val)
        ));
        instantCard.addView(spacer(10));

        instantCard.addView(label("Applicable qualities", 13, true, textPrimary));
        instantCard.addView(spacer(6));
        LinearLayout qualWrap = new LinearLayout(this);
        qualWrap.setOrientation(LinearLayout.VERTICAL);
        String[][] qualOpts = {
            {"4k", "4K"}, {"1080p", "1080p"}, {"720p", "720p"},
            {"480p", "480p/SD"}, {"auto", "Auto"}, {"unknown", "Unknown"}
        };
        final List<String> selectedQuals = new ArrayList<>(libraryStore.getInstantPlayQualities());
        final List<Button> qualBtns = new ArrayList<>();
        final LinearLayout qualPriorityWrap = new LinearLayout(this);
        qualPriorityWrap.setOrientation(LinearLayout.VERTICAL);
        final TextView qualHint = label("", 11, false, textSecondary);
        qualHint.setPadding(0, dp(4), 0, 0);
        final Runnable[] renderQualUI = new Runnable[1];
        renderQualUI[0] = () -> {
            for (int i = 0; i < qualOpts.length; i++) {
                boolean active = selectedQuals.contains(qualOpts[i][0]);
                Button qb = qualBtns.get(i);
                qb.setTextColor(active ? onAccentColor : textPrimary);
                qb.setBackground(active
                    ? roundedBg(accentColor, 8, 0, 0)
                    : roundedBg(bgColor, 8, dividerColor, 1));
            }
            qualPriorityWrap.removeAllViews();
            if (selectedQuals.isEmpty()) {
                qualHint.setText("Tap one or more qualities. All off = any quality.");
                qualPriorityWrap.setVisibility(View.GONE);
                return;
            }
            if (selectedQuals.size() == 1) {
                qualHint.setText("Tap 2+ qualities to prioritize order (1st wins).");
                qualPriorityWrap.setVisibility(View.GONE);
                return;
            }
            qualHint.setText("Quality priority (1st wins):");
            qualPriorityWrap.setVisibility(View.VISIBLE);
            for (int i = 0; i < selectedQuals.size(); i++) {
                final int idx = i;
                final String qKey = selectedQuals.get(i);
                LinearLayout row = new LinearLayout(this);
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setGravity(Gravity.CENTER_VERTICAL);
                row.setBackground(roundedBg(bgColor, 8, dividerColor, 1));
                row.setPadding(dp(8), dp(5), dp(6), dp(5));

                TextView numTv = label(String.valueOf(i + 1), 11, true, onAccentColor);
                numTv.setGravity(Gravity.CENTER);
                numTv.setBackground(roundedBg(accentColor, 6, 0, 0));
                LinearLayout.LayoutParams nLp = new LinearLayout.LayoutParams(dp(22), dp(22));
                nLp.setMargins(0, 0, dp(8), 0);
                row.addView(numTv, nLp);

                TextView nameTv = label(instantPlayQualityLabel(qKey), 12, true, textPrimary);
                row.addView(nameTv, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

                Button upBtn = flatButton("↑", idx == 0 ? textSecondary : textPrimary);
                upBtn.setEnabled(idx > 0);
                upBtn.setAlpha(idx == 0 ? 0.35f : 1f);
                upBtn.setOnClickListener(v -> {
                    if (idx <= 0) return;
                    Collections.swap(selectedQuals, idx, idx - 1);
                    libraryStore.setInstantPlayQualities(selectedQuals);
                    renderQualUI[0].run();
                });
                row.addView(upBtn, new LinearLayout.LayoutParams(dp(30), dp(28)));

                Button downBtn = flatButton("↓", idx == selectedQuals.size() - 1 ? textSecondary : textPrimary);
                downBtn.setEnabled(idx < selectedQuals.size() - 1);
                downBtn.setAlpha(idx < selectedQuals.size() - 1 ? 1f : 0.35f);
                downBtn.setOnClickListener(v -> {
                    if (idx >= selectedQuals.size() - 1) return;
                    Collections.swap(selectedQuals, idx, idx + 1);
                    libraryStore.setInstantPlayQualities(selectedQuals);
                    renderQualUI[0].run();
                });
                row.addView(downBtn, new LinearLayout.LayoutParams(dp(30), dp(28)));

                Button delBtn = flatButton("×", Color.rgb(255, 78, 69));
                delBtn.setTextSize(15f);
                delBtn.setOnClickListener(v -> {
                    selectedQuals.remove(idx);
                    libraryStore.setInstantPlayQualities(selectedQuals);
                    renderQualUI[0].run();
                });
                row.addView(delBtn, new LinearLayout.LayoutParams(dp(30), dp(28)));

                LinearLayout.LayoutParams rLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
                );
                rLp.setMargins(0, dp(4), 0, 0);
                qualPriorityWrap.addView(row, rLp);
            }
        };
        LinearLayout curQualRow = null;
        for (int i = 0; i < qualOpts.length; i++) {
            int col = i % 3;
            if (col == 0) {
                curQualRow = new LinearLayout(this);
                curQualRow.setOrientation(LinearLayout.HORIZONTAL);
                LinearLayout.LayoutParams rowLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
                );
                if (i > 0) rowLp.setMargins(0, dp(4), 0, 0);
                qualWrap.addView(curQualRow, rowLp);
            }
            final String qKey = qualOpts[i][0];
            final String qLabel = qualOpts[i][1];
            Button qb = new Button(this);
            qb.setText(qLabel);
            qb.setAllCaps(false);
            qb.setTextSize(10.5f);
            qb.setTypeface(null, Typeface.BOLD);
            qb.setSingleLine(true);
            qb.setPadding(dp(4), 0, dp(4), 0);
            qb.setMinimumWidth(0);
            qb.setMinWidth(0);
            qb.setStateListAnimator(null);
            qb.setOnClickListener(v -> {
                if (selectedQuals.contains(qKey)) selectedQuals.remove(qKey);
                else selectedQuals.add(qKey);
                libraryStore.setInstantPlayQualities(selectedQuals);
                renderQualUI[0].run();
            });
            qualBtns.add(qb);
            LinearLayout.LayoutParams qlp = new LinearLayout.LayoutParams(0, dp(34), 1f);
            qlp.setMargins(0, 0, col == 2 ? 0 : dp(4), 0);
            curQualRow.addView(qb, qlp);
        }
        instantCard.addView(qualWrap);
        instantCard.addView(qualHint);
        instantCard.addView(qualPriorityWrap);
        renderQualUI[0].run();
        instantCard.addView(spacer(10));

        instantCard.addView(label("Max file size", 13, true, textPrimary));
        instantCard.addView(spacer(6));
        double curMaxGb = libraryStore.getInstantPlayMaxSizeGbDouble();
        boolean isPresetSize = curMaxGb == 0.0 || curMaxGb == 2.0 || curMaxGb == 5.0 || curMaxGb == 15.0;
        String activeSizeKey = isPresetSize ? String.valueOf((int) Math.round(curMaxGb)) : "custom";
        final TextView customSizeReadout = label(
            isPresetSize ? "" : "Custom limit: ≤ " + formatSizeGb(curMaxGb) + " GB",
            11, true, accentColor
        );
        customSizeReadout.setVisibility(isPresetSize ? View.GONE : View.VISIBLE);
        customSizeReadout.setPadding(0, dp(4), 0, 0);

        String[][] sizeOpts = {
            {"0", "Any"}, {"2", "≤ 2 GB"}, {"5", "≤ 5 GB"}, {"15", "≤ 15 GB"}, {"custom", "Custom"}
        };
        LinearLayout sizeRow = new LinearLayout(this);
        sizeRow.setOrientation(LinearLayout.HORIZONTAL);
        final List<Button> sizeBtns = new ArrayList<>();
        final String[] sizeState = {activeSizeKey};
        Runnable refreshSizeButtons = () -> {
            for (int i = 0; i < sizeOpts.length; i++) {
                boolean active = sizeOpts[i][0].equals(sizeState[0]);
                Button sb = sizeBtns.get(i);
                sb.setTextColor(active ? onAccentColor : textPrimary);
                sb.setBackground(active
                    ? roundedBg(accentColor, 8, 0, 0)
                    : roundedBg(bgColor, 8, dividerColor, 1));
            }
        };
        for (int i = 0; i < sizeOpts.length; i++) {
            final String sKey = sizeOpts[i][0];
            final String sLabel = sizeOpts[i][1];
            Button sb = new Button(this);
            sb.setText(sLabel);
            sb.setAllCaps(false);
            sb.setTextSize(10f);
            sb.setTypeface(null, Typeface.BOLD);
            sb.setSingleLine(true);
            sb.setPadding(dp(2), 0, dp(2), 0);
            sb.setMinimumWidth(0);
            sb.setMinWidth(0);
            sb.setStateListAnimator(null);
            sb.setOnClickListener(v -> {
                if ("custom".equals(sKey)) {
                    showCustomMaxSizeDialog(customSizeReadout, sizeState, refreshSizeButtons);
                } else {
                    double val = Double.parseDouble(sKey);
                    libraryStore.setInstantPlayMaxSizeGbDouble(val);
                    sizeState[0] = sKey;
                    customSizeReadout.setVisibility(View.GONE);
                    refreshSizeButtons.run();
                }
            });
            sizeBtns.add(sb);
            LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(0, dp(34), 1f);
            slp.setMargins(0, 0, i == sizeOpts.length - 1 ? 0 : dp(4), 0);
            sizeRow.addView(sb, slp);
        }
        refreshSizeButtons.run();
        instantCard.addView(sizeRow);
        instantCard.addView(customSizeReadout);
        TextView sizeCapHint = label("When a size cap is set, streams with unknown size are skipped.", 11, false, textSecondary);
        sizeCapHint.setPadding(0, dp(4), 0, 0);
        instantCard.addView(sizeCapHint);
        instantCard.addView(spacer(10));
        instantCard.addView(divider());
        instantCard.addView(spacer(8));

        // Instant Play stream language priority queue
        LinearLayout langHead = new LinearLayout(this);
        langHead.setOrientation(LinearLayout.HORIZONTAL);
        langHead.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout langTexts = new LinearLayout(this);
        langTexts.setOrientation(LinearLayout.VERTICAL);
        langTexts.addView(label("Instant Play stream language", 13, true, textPrimary));
        langTexts.addView(label("Prioritized in order; falls back to others", 11, false, textSecondary));
        langHead.addView(langTexts, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        Button addLangBtn = outlineButton("+ Add lang");
        addLangBtn.setTextSize(11f);
        addLangBtn.setPadding(dp(10), 0, dp(10), 0);
        langHead.addView(addLangBtn, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(32)));
        instantCard.addView(langHead);
        instantCard.addView(spacer(6));

        final LinearLayout langPriorityWrap = new LinearLayout(this);
        langPriorityWrap.setOrientation(LinearLayout.VERTICAL);
        instantCard.addView(langPriorityWrap);
        final View requireLangRow = toggleRow(
            "Require preferred language",
            "Open Details if no stream matches a listed language",
            libraryStore.getInstantPlayRequireLang(),
            v -> libraryStore.setInstantPlayRequireLang(v)
        );
        instantCard.addView(requireLangRow);
        final TextView requireLangHint = label(
            "Add at least 1 language above for this rule to take effect.",
            10, false, textSecondary
        );
        requireLangHint.setPadding(0, 0, 0, dp(2));
        instantCard.addView(requireLangHint);
        final Runnable[] renderLangList = new Runnable[1];
        renderLangList[0] = () -> {
            langPriorityWrap.removeAllViews();
            List<String> list = new ArrayList<>(libraryStore.getInstantPlayLanguages());
            requireLangRow.setAlpha(list.isEmpty() ? 0.6f : 1f);
            requireLangHint.setVisibility(list.isEmpty() ? View.VISIBLE : View.GONE);
            if (list.isEmpty()) {
                TextView emptyTv = label("Any language (no language priority).", 11, false, textSecondary);
                emptyTv.setPadding(0, dp(2), 0, dp(4));
                langPriorityWrap.addView(emptyTv);
                return;
            }
            for (int i = 0; i < list.size(); i++) {
                final int idx = i;
                final String code = list.get(i);
                LinearLayout row = new LinearLayout(this);
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setGravity(Gravity.CENTER_VERTICAL);
                row.setBackground(roundedBg(bgColor, 8, dividerColor, 1));
                row.setPadding(dp(8), dp(6), dp(6), dp(6));

                TextView numTv = label(String.valueOf(i + 1), 11, true, onAccentColor);
                numTv.setGravity(Gravity.CENTER);
                numTv.setBackground(roundedBg(accentColor, 6, 0, 0));
                LinearLayout.LayoutParams nLp = new LinearLayout.LayoutParams(dp(22), dp(22));
                nLp.setMargins(0, 0, dp(8), 0);
                row.addView(numTv, nLp);

                TextView nameTv = label(instantPlayLanguageLabel(code), 12, true, textPrimary);
                nameTv.setSingleLine(true);
                nameTv.setEllipsize(TextUtils.TruncateAt.END);
                row.addView(nameTv, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

                Button upBtn = flatButton("↑", idx == 0 ? textSecondary : textPrimary);
                upBtn.setEnabled(idx > 0);
                upBtn.setAlpha(idx == 0 ? 0.35f : 1f);
                upBtn.setOnClickListener(v -> {
                    if (idx <= 0) return;
                    Collections.swap(list, idx, idx - 1);
                    libraryStore.setInstantPlayLanguages(list);
                    renderLangList[0].run();
                });
                row.addView(upBtn, new LinearLayout.LayoutParams(dp(30), dp(28)));

                Button downBtn = flatButton("↓", idx == list.size() - 1 ? textSecondary : textPrimary);
                downBtn.setEnabled(idx < list.size() - 1);
                downBtn.setAlpha(idx == list.size() - 1 ? 0.35f : 1f);
                downBtn.setOnClickListener(v -> {
                    if (idx >= list.size() - 1) return;
                    Collections.swap(list, idx, idx + 1);
                    libraryStore.setInstantPlayLanguages(list);
                    renderLangList[0].run();
                });
                row.addView(downBtn, new LinearLayout.LayoutParams(dp(30), dp(28)));

                Button delBtn = flatButton("×", Color.rgb(255, 78, 69));
                delBtn.setTextSize(15f);
                delBtn.setOnClickListener(v -> {
                    list.remove(idx);
                    libraryStore.setInstantPlayLanguages(list);
                    renderLangList[0].run();
                });
                row.addView(delBtn, new LinearLayout.LayoutParams(dp(30), dp(28)));

                LinearLayout.LayoutParams rLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
                );
                rLp.setMargins(0, 0, 0, dp(5));
                langPriorityWrap.addView(row, rLp);
            }
        };
        renderLangList[0].run();
        addLangBtn.setOnClickListener(v -> showInstantPlayLanguagePicker(renderLangList[0]));

        instantCard.addView(spacer(4));
        instantCard.addView(divider());
        instantCard.addView(spacer(8));

        // Preferred addons priority queue
        LinearLayout addonHead = new LinearLayout(this);
        addonHead.setOrientation(LinearLayout.HORIZONTAL);
        addonHead.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout addonTexts = new LinearLayout(this);
        addonTexts.setOrientation(LinearLayout.VERTICAL);
        addonTexts.addView(label("Preferred addons", 13, true, textPrimary));
        addonTexts.addView(label("Prioritized in order; falls back to others", 11, false, textSecondary));
        addonHead.addView(addonTexts, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        Button addAddonBtn = outlineButton("+ Add addon");
        addAddonBtn.setTextSize(11f);
        addAddonBtn.setPadding(dp(10), 0, dp(10), 0);
        addonHead.addView(addAddonBtn, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(32)));
        instantCard.addView(addonHead);
        instantCard.addView(spacer(6));

        final LinearLayout priorityWrap = new LinearLayout(this);
        priorityWrap.setOrientation(LinearLayout.VERTICAL);
        instantCard.addView(priorityWrap);
        final Runnable[] renderPriorityList = new Runnable[1];
        renderPriorityList[0] = () -> {
            priorityWrap.removeAllViews();
            List<String> list = new ArrayList<>(libraryStore.getInstantPlayAddons());
            if (list.isEmpty()) {
                TextView emptyTv = label("Any enabled addon (uses Stream sorting).", 11, false, textSecondary);
                emptyTv.setPadding(0, dp(2), 0, dp(4));
                priorityWrap.addView(emptyTv);
                return;
            }
            for (int i = 0; i < list.size(); i++) {
                final int idx = i;
                final String aName = list.get(i);
                LinearLayout row = new LinearLayout(this);
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setGravity(Gravity.CENTER_VERTICAL);
                row.setBackground(roundedBg(bgColor, 8, dividerColor, 1));
                row.setPadding(dp(8), dp(6), dp(6), dp(6));

                TextView numTv = label(String.valueOf(i + 1), 11, true, onAccentColor);
                numTv.setGravity(Gravity.CENTER);
                numTv.setBackground(roundedBg(accentColor, 6, 0, 0));
                LinearLayout.LayoutParams nLp = new LinearLayout.LayoutParams(dp(22), dp(22));
                nLp.setMargins(0, 0, dp(8), 0);
                row.addView(numTv, nLp);

                TextView nameTv = label(aName, 12, true, textPrimary);
                nameTv.setSingleLine(true);
                nameTv.setEllipsize(TextUtils.TruncateAt.END);
                row.addView(nameTv, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

                Button upBtn = flatButton("↑", idx == 0 ? textSecondary : textPrimary);
                upBtn.setEnabled(idx > 0);
                upBtn.setAlpha(idx == 0 ? 0.35f : 1f);
                upBtn.setOnClickListener(v -> {
                    if (idx <= 0) return;
                    Collections.swap(list, idx, idx - 1);
                    libraryStore.setInstantPlayAddons(list);
                    renderPriorityList[0].run();
                });
                row.addView(upBtn, new LinearLayout.LayoutParams(dp(30), dp(28)));

                Button downBtn = flatButton("↓", idx == list.size() - 1 ? textSecondary : textPrimary);
                downBtn.setEnabled(idx < list.size() - 1);
                downBtn.setAlpha(idx == list.size() - 1 ? 0.35f : 1f);
                downBtn.setOnClickListener(v -> {
                    if (idx >= list.size() - 1) return;
                    Collections.swap(list, idx, idx + 1);
                    libraryStore.setInstantPlayAddons(list);
                    renderPriorityList[0].run();
                });
                row.addView(downBtn, new LinearLayout.LayoutParams(dp(30), dp(28)));

                Button delBtn = flatButton("×", Color.rgb(255, 78, 69));
                delBtn.setTextSize(15f);
                delBtn.setOnClickListener(v -> {
                    list.remove(idx);
                    libraryStore.setInstantPlayAddons(list);
                    renderPriorityList[0].run();
                });
                row.addView(delBtn, new LinearLayout.LayoutParams(dp(30), dp(28)));

                LinearLayout.LayoutParams rLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
                );
                rLp.setMargins(0, 0, 0, dp(5));
                priorityWrap.addView(row, rLp);
            }
        };
        renderPriorityList[0].run();
        addAddonBtn.setOnClickListener(v -> showInstantPlayAddonPicker(renderPriorityList[0]));

        instantCard.addView(spacer(8));
        instantCard.addView(label("Stop searching after", 13, true, textPrimary));
        instantCard.addView(label("Longer gives slow addons more time. You can still cancel.", 11, false, textSecondary));
        instantCard.addView(spacer(6));
        instantCard.addView(segmentedRow(
            new String[][]{{"20", "20 s"}, {"35", "35 s"}, {"50", "50 s"}, {"75", "75 s"}},
            String.valueOf(libraryStore.getInstantPlayTimeoutSec()),
            val -> libraryStore.setInstantPlayTimeoutSec(Integer.parseInt(val))
        ));
        instantCard.addView(spacer(10));
        instantCard.addView(label("Wait for preferred addon", 13, true, textPrimary));
        instantCard.addView(label("After another addon already has a match.", 11, false, textSecondary));
        instantCard.addView(spacer(6));
        instantCard.addView(segmentedRow(
            new String[][]{{"3", "3 s"}, {"6", "6 s"}, {"12", "12 s"}, {"20", "20 s"}},
            String.valueOf(libraryStore.getInstantPlayPreferredWaitSec()),
            val -> libraryStore.setInstantPlayPreferredWaitSec(Integer.parseInt(val))
        ));
        instantCard.addView(spacer(8));

        instantCard.addView(spacer(2));
        instantCard.addView(divider());
        instantCard.addView(toggleRow(
            "Wi-Fi only",
            "On mobile data, open Details so you can pick a stream size",
            libraryStore.getInstantPlayWifiOnly(),
            v -> libraryStore.setInstantPlayWifiOnly(v)
        ));

        TextView instantNote = label(
            "Priority order: Preferred addons → Stream language → Quality priority → Stream sorting. If no stream meets your rules, or if Wi-Fi only blocks it, the details page opens automatically.",
            11, false, textSecondary
        );
        instantNote.setPadding(0, dp(4), 0, 0);
        instantCard.addView(instantNote);
        bodyContainer.addView(instantCard);
    }

    private String formatSizeGb(double gb) {
        if (gb <= 0.0) return "Any";
        if (Math.abs(gb - Math.rint(gb)) < 0.001) return String.valueOf((int) Math.rint(gb));
        return String.format(java.util.Locale.US, "%.2f", gb).replaceAll("0+$", "").replaceAll("\\.$", "");
    }

    private void showCustomMaxSizeDialog(TextView readout, String[] sizeState, Runnable refreshSizeButtons) {
        EditText input = new EditText(this);
        input.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL);
        input.setHint("e.g. 1.5");
        double cur = libraryStore.getInstantPlayMaxSizeGbDouble();
        if (cur > 0.0) input.setText(formatSizeGb(cur));
        input.setTextColor(textPrimary);
        input.setHintTextColor(textSecondary);
        input.setBackground(roundedBg(bgColor, 10, dividerColor, 1));
        input.setPadding(dp(12), dp(10), dp(12), dp(10));

        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(20), dp(8), dp(20), dp(4));
        box.addView(label("Enter max stream size in GB (decimals allowed, max 200 GB).", 12, false, textSecondary));
        box.addView(spacer(8));
        box.addView(input);

        new AlertDialog.Builder(this)
            .setTitle("Custom max file size")
            .setView(box)
            .setPositiveButton("Apply", (d, w) -> {
                String raw = input.getText().toString().trim().replace(',', '.');
                try {
                    double parsed = Double.parseDouble(raw);
                    if (parsed <= 0.0 || Double.isNaN(parsed) || Double.isInfinite(parsed)) {
                        Toast.makeText(this, "Enter a value greater than 0 GB.", Toast.LENGTH_SHORT).show();
                        return;
                    }
                    double clamped = Math.min(200.0, Math.round(parsed * 100.0) / 100.0);
                    libraryStore.setInstantPlayMaxSizeGbDouble(clamped);
                    if (clamped == 2.0 || clamped == 5.0 || clamped == 15.0) {
                        sizeState[0] = String.valueOf((int) Math.round(clamped));
                        readout.setVisibility(View.GONE);
                    } else {
                        sizeState[0] = "custom";
                        readout.setText("Custom limit: ≤ " + formatSizeGb(clamped) + " GB");
                        readout.setVisibility(View.VISIBLE);
                    }
                    refreshSizeButtons.run();
                } catch (Throwable t) {
                    Toast.makeText(this, "Enter a valid number like 1.5.", Toast.LENGTH_SHORT).show();
                }
            })
            .setNegativeButton("Cancel", null)
            .show();
    }

    private void showInstantPlayAddonPicker(Runnable onChanged) {
        List<String> existing = libraryStore.getInstantPlayAddons();
        Set<String> existingLower = new HashSet<>();
        for (String name : existing) existingLower.add(name.toLowerCase(java.util.Locale.US));

        List<String> available = new ArrayList<>();
        for (LoadedAddon addon : addons) {
            if (!addonStore.isEnabled(addon.manifestUrl)) continue;
            if (!StremioClient.supportsResource(addon.manifest, "stream", "movie", null)
                && !StremioClient.supportsResource(addon.manifest, "stream", "series", null)) continue;
            String n = addon.name != null ? addon.name.trim() : "";
            if (!n.isEmpty() && !existingLower.contains(n.toLowerCase(java.util.Locale.US)) && !available.contains(n)) {
                available.add(n);
            }
        }
        if (available.isEmpty()) {
            Toast.makeText(this, "All enabled stream addons are already prioritized.", Toast.LENGTH_SHORT).show();
            return;
        }
        CharSequence[] items = available.toArray(new CharSequence[0]);
        new AlertDialog.Builder(this)
            .setTitle("Add preferred addon")
            .setItems(items, (d, idx) -> {
                List<String> next = new ArrayList<>(libraryStore.getInstantPlayAddons());
                next.add(available.get(idx));
                libraryStore.setInstantPlayAddons(next);
                if (onChanged != null) onChanged.run();
            })
            .setNegativeButton("Cancel", null)
            .show();
    }

    private static final String[][] INSTANT_PLAY_LANG_OPTIONS = {
        {"en", "English"},
        {"bn", "Bengali"},
        {"hi", "Hindi"},
        {"multi", "Multi / Dual Audio"},
        {"ta", "Tamil"},
        {"te", "Telugu"},
        {"ml", "Malayalam"},
        {"kn", "Kannada"},
        {"pa", "Punjabi"},
        {"ur", "Urdu"},
        {"ar", "Arabic"},
        {"tr", "Turkish"},
        {"ja", "Japanese"},
        {"ko", "Korean"},
        {"es", "Spanish"},
        {"fr", "French"},
        {"de", "German"},
        {"it", "Italian"},
        {"pt", "Portuguese"},
        {"ru", "Russian"},
        {"zh", "Chinese"},
        {"id", "Indonesian"},
        {"th", "Thai"},
        {"vi", "Vietnamese"},
        {"fa", "Persian"},
    };

    private static String instantPlayLanguageLabel(String code) {
        if (code == null) return "";
        String lower = code.trim().toLowerCase(java.util.Locale.US);
        for (String[] opt : INSTANT_PLAY_LANG_OPTIONS) {
            if (opt[0].equals(lower)) return opt[1];
        }
        return lower.toUpperCase(java.util.Locale.US);
    }

    private static String instantPlayQualityLabel(String qKey) {
        if ("4k".equals(qKey)) return "4K";
        if ("480p".equals(qKey)) return "480p/SD";
        if ("auto".equals(qKey)) return "Auto";
        if ("unknown".equals(qKey)) return "Unknown";
        return qKey != null ? qKey : "";
    }

    private void showInstantPlayLanguagePicker(Runnable onChanged) {
        List<String> existing = libraryStore.getInstantPlayLanguages();
        List<String[]> available = new ArrayList<>();
        for (String[] opt : INSTANT_PLAY_LANG_OPTIONS) {
            if (!existing.contains(opt[0])) available.add(opt);
        }
        if (available.isEmpty()) {
            Toast.makeText(this, "All languages are already prioritized.", Toast.LENGTH_SHORT).show();
            return;
        }
        CharSequence[] items = new CharSequence[available.size()];
        for (int i = 0; i < available.size(); i++) items[i] = available.get(i)[1];
        new AlertDialog.Builder(this)
            .setTitle("Add preferred language")
            .setItems(items, (d, idx) -> {
                List<String> next = new ArrayList<>(libraryStore.getInstantPlayLanguages());
                next.add(available.get(idx)[0]);
                libraryStore.setInstantPlayLanguages(next);
                if (onChanged != null) onChanged.run();
            })
            .setNegativeButton("Cancel", null)
            .show();
    }

    private void renderAddonsPage() {
        findCloudStreamSettings();
        bodyContainer.addView(addonOverviewCard(), cardSpacing());
        bodyContainer.addView(compactSectionHead("Add addon", null, false));
        LinearLayout addonCard = settingsCard();
        EditText input = new EditText(this);
        input.setInputType(InputType.TYPE_TEXT_VARIATION_URI);
        input.setHint("https://.../manifest.json");
        input.setSingleLine(true);
        input.setTextSize(12.5f);
        input.setTextColor(textPrimary);
        input.setHintTextColor(textSecondary);
        input.setTypeface(Typeface.MONOSPACE);
        input.setBackground(roundedBg(subtleInnerFill(), 13, dividerColor, 1));
        input.setPadding(dp(13), dp(10), dp(13), dp(10));
        if (!addonDraftUrl.isEmpty()) input.setText(addonDraftUrl);
        input.setEnabled(!addonInstalling);
        addonCard.addView(input);

        LinearLayout installRow = new LinearLayout(this);
        installRow.setOrientation(LinearLayout.HORIZONTAL);
        installRow.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams btnLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(42));
        btnLp.setMargins(0, dp(9), 0, dp(8));

        Button addBtn = primaryRoundedButton(addonInstalling ? "Checking manifest..." : "Install addon");
        addBtn.setBackground(pressable(roundedBg(accentColor, 999, 0, 0)));
        addBtn.setTextSize(13f);
        addBtn.setEnabled(!addonInstalling);
        addBtn.setAlpha(addonInstalling ? 0.7f : 1f);
        installRow.addView(addBtn, new LinearLayout.LayoutParams(0, dp(42), 1f));

        if (addonInstalling) {
            ProgressBar spin = new ProgressBar(this);
            spin.setIndeterminateTintList(ColorStateList.valueOf(accentColor));
            LinearLayout.LayoutParams sLp = new LinearLayout.LayoutParams(dp(22), dp(22));
            sLp.setMargins(dp(10), 0, dp(4), 0);
            installRow.addView(spin, sLp);
        }
        addonCard.addView(installRow, btnLp);

        if (addonInstallError != null && !addonInstallError.isEmpty()) {
            LinearLayout errBanner = new LinearLayout(this);
            errBanner.setOrientation(LinearLayout.HORIZONTAL);
            errBanner.setGravity(Gravity.CENTER_VERTICAL);
            errBanner.setBackground(roundedBg(softTint(Color.rgb(248, 113, 113), 36), 12, softTint(Color.rgb(248, 113, 113), 100), 1));
            errBanner.setPadding(dp(11), dp(8), dp(8), dp(8));
            TextView errTv = label(addonInstallError, 11, false, statusRedText());
            errBanner.addView(errTv, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            Button dismissBtn = flatButton("×", statusRedText());
            dismissBtn.setTextSize(15f);
            dismissBtn.setOnClickListener(v -> {
                addonInstallError = "";
                renderActiveTab();
            });
            errBanner.addView(dismissBtn, new LinearLayout.LayoutParams(dp(30), dp(28)));
            LinearLayout.LayoutParams eLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            );
            eLp.setMargins(0, 0, 0, dp(8));
            addonCard.addView(errBanner, eLp);
        }

        TextView hintTv = label(
            "Installed addon manifests stay stored privately on your device inside encrypted app storage.",
            11, false, textSecondary
        );
        hintTv.setLineSpacing(dp(2), 1f);
        addonCard.addView(hintTv);

        addBtn.setOnClickListener(v -> {
            if (addonInstalling) return;
            String raw = input.getText().toString().trim();
            if (raw.isEmpty()) {
                addonInstallError = "Paste a manifest.json URL first.";
                renderActiveTab();
                return;
            }
            addonDraftUrl = raw;
            addonInstallError = "";
            addonInstalling = true;
            hideKeyboard(input);
            renderActiveTab();
            safeExec(() -> {
                StremioClient.Result<JSONObject> res = client.fetchManifest(raw);
                if (res.error == null && res.data != null) {
                    final String installedName = res.data.optString("name", "Addon");
                    main.post(() -> {
                        addonInstalling = false;
                        if (isFinishing() || isDestroyed()) return;
                        addonStore.addManifestUrl(raw);
                        addonDraftUrl = "";
                        addonInstallError = "";
                        Toast.makeText(this, "Installed " + installedName, Toast.LENGTH_SHORT).show();
                        reloadAddonsAndRender();
                    });
                    return;
                }

                String rawLower = raw.toLowerCase(Locale.US);
                String errLower = res.error != null ? res.error.toLowerCase(Locale.US) : "";
                if (rawLower.contains("cncverse.dpdns.org") && errLower.contains("profile_required")) {
                    main.post(() -> {
                        addonInstalling = false;
                        if (isFinishing() || isDestroyed()) return;
                        addonInstallError = "CNCVerse requires a profile-specific manifest URL from cncverse.dpdns.org, or tap Quick add · CNC Repo below.";
                        if ("settings".equals(activeTab) && "addons".equals(settingsPage)) {
                            renderActiveTab();
                        }
                    });
                    return;
                }

                CloudstreamBridge bridge = new CloudstreamBridge(this);
                boolean looksLikeRepo = rawLower.contains("plugins.json")
                    || rawLower.contains("repo.json")
                    || rawLower.contains("cnc.json")
                    || (bridge.getRepoStore().hasUserConsent() && !rawLower.endsWith("/manifest.json"));
                if (looksLikeRepo && bridge.getRepoStore().hasUserConsent()) {
                    StremioClient.Result<JSONObject> csRes = bridge.syncRepository(raw);
                    if (csRes.error == null && csRes.data != null) {
                        bridge.syncVirtualAddonRegistration(addonStore);
                        try {
                            app.tubestream.extension.cloudstream.CloudStreamBridge.addRepository(raw);
                        } catch (Throwable ignored) {}
                        final String repoName = csRes.data.optString("name", "Repository");
                        JSONArray pArr = csRes.data.optJSONArray("plugins");
                        final int pCount = pArr != null ? pArr.length() : 0;
                        main.post(() -> {
                            addonInstalling = false;
                            if (isFinishing() || isDestroyed()) return;
                            addonDraftUrl = "";
                            addonInstallError = "";
                            Toast.makeText(this, "Synced CloudStream repo " + repoName + " (" + pCount + " plugins)", Toast.LENGTH_SHORT).show();
                            reloadAddonsAndRender();
                        });
                        return;
                    }
                }

                final String finalErr = res.error != null ? res.error : "Invalid manifest URL or unreachable addon.";
                main.post(() -> {
                    addonInstalling = false;
                    if (isFinishing() || isDestroyed()) return;
                    addonInstallError = finalErr;
                    if ("settings".equals(activeTab) && "addons".equals(settingsPage)) {
                        renderActiveTab();
                    }
                });
            });
        });

        bodyContainer.addView(addonCard);
        renderInstalledAddons();
    }

    private View addonOverviewCard() {
        int active = 0;
        int issues = 0;
        for (LoadedAddon addon : addons) {
            boolean offline = OFFLINE_ADDON_NAME.equals(addon.name);
            if (offline) {
                issues++;
            } else if (addonStore.isEnabled(addon.manifestUrl)) {
                active++;
            }
        }
        LinearLayout card = settingsCard();
        card.setOrientation(LinearLayout.HORIZONTAL);
        card.addView(addonStat(addons.size(), "Addons", readableAccentColor()), statCellLp(0, 4));
        card.addView(addonStat(active, "Active", statusGreenText()), statCellLp(4, 4));
        card.addView(addonStat(issues, "Issues", statusRedText()), statCellLp(4, 0));
        return card;
    }

    private LinearLayout.LayoutParams statCellLp(int leftDp, int rightDp) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        lp.setMargins(dp(leftDp), 0, dp(rightDp), 0);
        return lp;
    }

    private View addonStat(int value, String caption, int valueColor) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setGravity(Gravity.CENTER_HORIZONTAL);
        box.setBackground(roundedBg(subtleInnerFill(), 14, dividerColor, 1));
        box.setPadding(dp(8), dp(10), dp(8), dp(10));
        TextView num = label(String.valueOf(value), 20, true, valueColor);
        num.setIncludeFontPadding(false);
        box.addView(num);
        TextView lbl = label(caption, 10, true, textSecondary);
        lbl.setPadding(0, dp(3), 0, 0);
        box.addView(lbl);
        return box;
    }

    private void renderInstalledAddons() {
        bodyContainer.addView(compactSectionHead("Installed addons", String.valueOf(addons.size()), false));
        boolean byPriority = "priority".equals(libraryStore.getStreamSort());
        TextView hint = label(
            byPriority
                ? "Drag to set priority; sources are sorted by priority order."
                : "Drag to set priority; sources are currently sorted by " + streamSortDisplay(libraryStore.getStreamSort()).toLowerCase(Locale.US) + ".",
            11, false, textSecondary
        );
        hint.setPadding(dp(4), 0, dp(4), dp(8));
        bodyContainer.addView(hint);

        LinearLayout sortBtn = new LinearLayout(this);
        sortBtn.setOrientation(LinearLayout.HORIZONTAL);
        sortBtn.setGravity(Gravity.CENTER);
        int sortBg = byPriority ? accentColor : softTint(accentColor, darkMode ? 44 : 26);
        int sortStroke = byPriority ? softTint(Color.WHITE, 45) : softTint(accentColor, darkMode ? 105 : 68);
        int sortFg = byPriority ? onAccentColor : readableAccentColor();
        sortBtn.setBackground(pressable(roundedBg(sortBg, 999, sortStroke, 1)));
        ImageView sortIcon = new ImageView(this);
        sortIcon.setImageDrawable(UiIcons.get("sort", sortFg));
        LinearLayout.LayoutParams sIconLp = new LinearLayout.LayoutParams(dp(14), dp(14));
        sIconLp.rightMargin = dp(6);
        sortBtn.addView(sortIcon, sIconLp);
        sortBtn.addView(label(byPriority ? "Sorting sources by priority" : "Sort sources by priority", 12, true, sortFg));
        sortBtn.setOnClickListener(v -> {
            libraryStore.setStreamSort(byPriority ? "cached" : "priority");
            renderActiveTab();
        });
        LinearLayout.LayoutParams sortLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(38));
        sortLp.bottomMargin = dp(10);
        bodyContainer.addView(sortBtn, sortLp);

        HorizontalScrollView filterScroll = new HorizontalScrollView(this);
        filterScroll.setHorizontalScrollBarEnabled(false);
        LinearLayout filterRow = new LinearLayout(this);
        filterRow.setOrientation(LinearLayout.HORIZONTAL);
        String[][] filters = {
            {"all", "All"}, {"active", "Active"}, {"paused", "Paused"}, {"issues", "Issues"}
        };
        for (String[] f : filters) {
            final String fid = f[0];
            filterRow.addView(filterChipPill(f[1], fid.equals(addonFilter), () -> {
                addonFilter = fid;
                renderActiveTab();
            }));
        }
        filterScroll.addView(filterRow);
        LinearLayout.LayoutParams fLp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        );
        fLp.bottomMargin = dp(10);
        bodyContainer.addView(filterScroll, fLp);

        java.util.Map<String, String> extensionIcons = new java.util.HashMap<>();
        for (CloudStreamExtension extension : app.tubestream.extension.cloudstream.CloudStreamBridge.installedExtensions()) {
            extensionIcons.put(extension.getInternalName(), extension.getIconUrl());
        }
        LinearLayout list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        int shown = 0;
        for (int i = 0; i < addons.size(); i++) {
            LoadedAddon addon = addons.get(i);
            boolean enabled = addonStore.isEnabled(addon.manifestUrl);
            boolean offline = OFFLINE_ADDON_NAME.equals(addon.name);
            if ("active".equals(addonFilter) && (!enabled || offline)) continue;
            if ("paused".equals(addonFilter) && (enabled || offline)) continue;
            if ("issues".equals(addonFilter) && !offline) continue;
            shown++;
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.bottomMargin = dp(9);
            list.addView(installedAddonCard(addon, i, list, extensionIcons, "all".equals(addonFilter)), lp);
        }
        if (shown == 0) {
            LinearLayout empty = settingsCard();
            TextView msg = label(
                addons.isEmpty() ? "No addons installed yet." : "No addons match this filter.",
                12, false, textSecondary
            );
            msg.setGravity(Gravity.CENTER);
            empty.addView(msg);
            list.addView(empty);
        }
        bodyContainer.addView(list);
    }

    private View installedAddonCard(LoadedAddon addon, int index, LinearLayout list,
            java.util.Map<String, String> extensionIcons, boolean canReorder) {
        final boolean enabled = addonStore.isEnabled(addon.manifestUrl);
        final boolean cloudStream = app.tubestream.extension.cloudstream.CloudStreamAddon.isAddonUrl(addon.manifestUrl);
        final String extensionName = cloudStream
            ? app.tubestream.extension.cloudstream.CloudStreamAddon.extensionOf(addon.manifestUrl) : "";
        final boolean offline = OFFLINE_ADDON_NAME.equals(addon.name);
        String name = addon.name;
        if (offline) {
            String host = Uri.parse(addon.manifestUrl).getHost();
            if (cloudStream) name = extensionName;
            else if (host != null) name = host;
        }

        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        int border = offline ? softTint(Color.rgb(248, 113, 113), 92) : dividerColor;
        card.setBackground(roundedBg(surfaceColor, 18, border, 1));
        card.setPadding(dp(12), dp(12), dp(12), dp(10));

        LinearLayout top = new LinearLayout(this);
        top.setGravity(Gravity.CENTER_VERTICAL);
        String logo = cloudStream ? extensionIcons.get(extensionName) : addon.manifest.optString("logo", "");
        View icon = cloudStreamIcon(logo, name);
        icon.setAlpha(enabled ? 1f : 0.6f);
        top.addView(icon);

        LinearLayout titles = new LinearLayout(this);
        titles.setOrientation(LinearLayout.VERTICAL);
        titles.setPadding(dp(10), 0, dp(8), 0);
        TextView title = label(name, 14, true, textPrimary);
        title.setSingleLine(true);
        title.setEllipsize(TextUtils.TruncateAt.END);
        titles.addView(title);

        LinearLayout metaRow = new LinearLayout(this);
        metaRow.setOrientation(LinearLayout.HORIZONTAL);
        metaRow.setGravity(Gravity.CENTER_VERTICAL);
        metaRow.setPadding(0, dp(3), 0, 0);
        TextView rank = label("#" + (index + 1), 10, true, textPrimary);
        rank.setPadding(dp(6), dp(1), dp(6), dp(1));
        rank.setBackground(roundedBg(subtleInnerFill(), 999, dividerColor, 1));
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
        );
        rlp.rightMargin = dp(6);
        metaRow.addView(rank, rlp);

        String version = addon.manifest.optString("version", "");
        String verSuffix = version.isEmpty() ? "" : " · v" + version;
        String stateText = offline ? "Unreachable" : (enabled ? "Active" + verSuffix : "Paused" + verSuffix);
        int stateColor = offline ? statusRedText() : (enabled ? statusGreenText() : textSecondary);
        TextView stateTv = label(stateText, 11, true, stateColor);
        stateTv.setSingleLine(true);
        stateTv.setEllipsize(TextUtils.TruncateAt.END);
        metaRow.addView(stateTv);
        titles.addView(metaRow);
        top.addView(titles, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        final FrameLayout sw = buildSwitch(enabled);
        sw.setOnClickListener(v -> {
            addonStore.setEnabled(addon.manifestUrl, !enabled);
            heroItems.clear();
            heroIndex = 0;
            renderActiveTab();
        });
        top.addView(sw, switchParams());
        card.addView(top);

        String description = addon.manifest.optString("description", "");
        if (!description.isEmpty()) {
            TextView about = label(description, 11, false, textSecondary);
            about.setMaxLines(2);
            about.setEllipsize(TextUtils.TruncateAt.END);
            about.setPadding(0, dp(7), 0, 0);
            card.addView(about);
        }
        String features = addonFeatures(addon, cloudStream);
        if (!features.isEmpty()) {
            TextView tags = label(features, 10, true, readableAccentColor());
            tags.setSingleLine(true);
            tags.setEllipsize(TextUtils.TruncateAt.END);
            tags.setPadding(0, dp(5), 0, 0);
            card.addView(tags);
        }
        String status = addonTestStatus.get(addon.manifestUrl);
        if (status != null && !status.isEmpty()) {
            int sColor = status.startsWith("OK") ? statusGreenText()
                : (status.startsWith("Failed") ? statusRedText() : readableAccentColor());
            TextView stTv = label(status, 11, true, sColor);
            stTv.setPadding(0, dp(4), 0, 0);
            card.addView(stTv);
        }

        View sep = insetDivider(0);
        LinearLayout.LayoutParams sepLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 1);
        sepLp.setMargins(0, dp(9), 0, dp(7));
        card.addView(sep, sepLp);

        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);

        TextView handle = label("≡", 17, false, textPrimary);
        handle.setGravity(Gravity.CENTER);
        handle.setBackground(roundedBg(subtleInnerFill(), 9, dividerColor, 1));
        handle.setContentDescription("Drag to change priority");
        handle.setAlpha(canReorder ? 1f : 0.4f);
        bar.addView(handle, new LinearLayout.LayoutParams(dp(32), dp(32)));
        if (canReorder) {
            attachRowDrag(handle, card, list, this::moveAddon);
        } else {
            handle.setOnClickListener(v ->
                Toast.makeText(this, "Switch to All to reorder priority", Toast.LENGTH_SHORT).show()
            );
        }
        bar.addView(compactIconSquare("chevron_up", "Move up", false, !canReorder || index == 0,
            () -> moveAddon(index, index - 1)));
        bar.addView(compactIconSquare("chevron_down", "Move down", false, !canReorder || index >= addons.size() - 1,
            () -> moveAddon(index, index + 1)));

        bar.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1f));

        bar.addView(compactIconSquare("sync", "Test connection", false, false, () -> testAddon(addon)));
        if (cloudStream && cloudStreamWithSettings.contains(extensionName)) {
            bar.addView(compactIconSquare("settings", "Extension settings", false, false, () -> {
                if (cloudStreamBusy) return;
                cloudStreamSettingsOpened = extensionName;
                app.tubestream.extension.cloudstream.CloudStreamBridge.openExtensionSettings(this, extensionName);
            }));
        }
        JSONObject hints = addon.manifest.optJSONObject("behaviorHints");
        if (hints != null && (hints.optBoolean("configurable") || hints.optBoolean("configurationRequired"))
                && addon.manifestUrl.startsWith("http") && addon.manifestUrl.contains("/manifest.json")) {
            String configure = addon.manifestUrl.replace("/manifest.json", "/configure");
            bar.addView(compactIconSquare("settings", "Configure", false, false,
                () -> ExternalLinks.open(this, configure)));
        }
        bar.addView(compactIconSquare("link", "Copy manifest link", false, false, () -> {
            ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm == null) return;
            cm.setPrimaryClip(ClipData.newPlainText("Addon manifest URL", addon.manifestUrl));
            Toast.makeText(this, "Copied manifest URL", Toast.LENGTH_SHORT).show();
        }));
        bar.addView(compactIconSquare("trash", "Remove addon", true, false, () -> confirmRemoveAddon(addon)));
        card.addView(bar);
        return card;
    }

    private String addonFeatures(LoadedAddon addon, boolean cloudStream) {
        List<String> features = new ArrayList<>();
        if (cloudStream) features.add("CloudStream");
        JSONArray catalogs = addon.manifest.optJSONArray("catalogs");
        if (catalogs != null && catalogs.length() > 0) {
            features.add(catalogs.length() + (catalogs.length() == 1 ? " catalog" : " catalogs"));
        }
        JSONArray resources = addon.manifest.optJSONArray("resources");
        for (int i = 0; resources != null && i < resources.length(); i++) {
            JSONObject object = resources.optJSONObject(i);
            String resource = object != null ? object.optString("name") : resources.optString(i);
            if ("stream".equals(resource)) features.add("Streams");
            else if ("subtitles".equals(resource)) features.add("Subtitles");
            else if ("meta".equals(resource)) features.add("Details");
        }
        return TextUtils.join("  ·  ", features);
    }

    private View addonAction(String iconName, String description, View.OnClickListener action) {
        ImageView button = new ImageView(this);
        button.setImageDrawable(UiIcons.get(iconName, textPrimary));
        button.setContentDescription(description);
        button.setPadding(dp(11), dp(11), dp(11), dp(11));
        HostUiBridge.applyHostRipple(button);
        button.setOnClickListener(action);
        button.setLayoutParams(new LinearLayout.LayoutParams(dp(44), dp(44)));
        return button;
    }

    private void moveAddon(int from, int to) {
        if (from < 0 || to < 0 || from >= addons.size() || to >= addons.size()) return;
        List<String> urls = addonStore.getManifestUrls();
        addonStore.moveManifestUrl(urls.indexOf(addons.get(from).manifestUrl), urls.indexOf(addons.get(to).manifestUrl));
        addons.add(to, addons.remove(from));
        heroItems.clear();
        heroIndex = 0;
        renderActiveTab();
    }

    private void testAddon(LoadedAddon addon) {
        addonTestStatus.put(addon.manifestUrl, "Testing...");
        renderActiveTab();
        final long startMs = System.currentTimeMillis();
        safeExec(() -> {
            StremioClient.Result<JSONObject> tRes = client.testManifestConnection(addon.manifestUrl);
            long elapsed = Math.max(1L, System.currentTimeMillis() - startMs);
            String msg = (tRes.error == null && tRes.data != null)
                ? "OK · " + elapsed + " ms"
                : "Failed · " + (tRes.error != null ? tRes.error : "Unreachable");
            main.post(() -> {
                if (isFinishing() || isDestroyed()) return;
                addonTestStatus.put(addon.manifestUrl, msg);
                if ("settings".equals(activeTab)) renderActiveTab();
            });
        });
    }

    private void confirmRemoveAddon(LoadedAddon addon) {
        new AlertDialog.Builder(this)
            .setTitle("Remove addon?")
            .setMessage("Remove \"" + addon.name + "\" from your installed addons?")
            .setPositiveButton("Remove", (d, w) -> {
                addonStore.removeManifestUrl(addon.manifestUrl);
                if (app.tubestream.extension.cloudstream.CloudStreamAddon.isAddonUrl(addon.manifestUrl)) {
                    app.tubestream.extension.cloudstream.CloudStreamBridge.uninstallExtension(
                        app.tubestream.extension.cloudstream.CloudStreamAddon.extensionOf(addon.manifestUrl));
                }
                libraryStore.restoreRowsOfAddon(addonTag(addon.manifestUrl));
                addonTestStatus.remove(addon.manifestUrl);
                addons.removeIf(a -> a.manifestUrl.equals(addon.manifestUrl));
                heroItems.clear();
                heroIndex = 0;
                renderActiveTab();
                reloadAddonsAndRender();
            })
            .setNegativeButton("Cancel", null)
            .show();
    }

    @android.annotation.TargetApi(31)
    private static final String EXTRA_REOPEN_APPEARANCE = "reopen_appearance";

    private void applyTheme() {
        getIntent().putExtra(EXTRA_REOPEN_APPEARANCE, true);
        recreate();
    }

    private void applyCustomColors() {
        bgColor = CustomColors.parse(libraryStore.getCustomBackground(), CustomColors.DEFAULT_BACKGROUND);
        accentColor = CustomColors.parse(libraryStore.getCustomAccent(), CustomColors.DEFAULT_ACCENT);
        int toward = darkMode ? Color.WHITE : Color.BLACK;
        surfaceColor = CustomColors.mix(bgColor, toward, 0.06f);
        surface2Color = CustomColors.mix(bgColor, toward, 0.12f);
        dividerColor = Color.argb(28, Color.red(toward), Color.green(toward), Color.blue(toward));
        textPrimary = CustomColors.mix(bgColor, toward, 0.94f);
        textSecondary = CustomColors.mix(bgColor, toward, 0.66f);
        accentContainerColor = Color.argb(48, Color.red(accentColor), Color.green(accentColor), Color.blue(accentColor));
        onAccentContainerColor = CustomColors.mix(accentColor, toward, 0.45f);
    }

    /** Two hex tiles with circular swatches and an auto-derived shade preview bar; nothing changes until Apply. */
    private View customColorEditor() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(0, dp(10), 0, 0);
        box.addView(divider());
        box.addView(spacer(10));

        LinearLayout grid = new LinearLayout(this);
        grid.setOrientation(LinearLayout.HORIZONTAL);
        final EditText[] accentRef = new EditText[1];
        final EditText[] bgRef = new EditText[1];
        final View[] chipViews = new View[4];

        Button apply = primaryRoundedButton("Apply colors");
        final Button[] applyRef = {apply};
        int startAccent = CustomColors.parse(libraryStore.getCustomAccent(), CustomColors.DEFAULT_ACCENT);
        apply.setBackground(roundedBg(startAccent, 12, 0, 0));
        apply.setTextColor(CustomColors.textOn(startAccent));

        accentRef[0] = customColorTile(grid, "Accent", "Pills & glow", libraryStore.getCustomAccent(), true, chipViews, applyRef);
        bgRef[0] = customColorTile(grid, "Background", "Base surface", libraryStore.getCustomBackground(), false, chipViews, applyRef);
        box.addView(grid);
        box.addView(spacer(8));

        LinearLayout derivedBar = new LinearLayout(this);
        derivedBar.setOrientation(LinearLayout.HORIZONTAL);
        derivedBar.setGravity(Gravity.CENTER_VERTICAL);
        derivedBar.setPadding(dp(10), dp(6), dp(10), dp(6));
        derivedBar.setBackground(roundedBg(surface2Color, 11, dividerColor, 1));
        derivedBar.addView(label("Auto shades (Card · Text)", 10, false, textSecondary),
            new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        for (int i = 0; i < 4; i++) {
            View chip = new View(this);
            chipViews[i] = chip;
            LinearLayout.LayoutParams cLp = new LinearLayout.LayoutParams(dp(14), dp(14));
            if (i < 3) cLp.setMarginEnd(dp(4));
            derivedBar.addView(chip, cLp);
        }
        updateDerivedShadeChips(chipViews, libraryStore.getCustomBackground());
        box.addView(derivedBar);

        apply.setOnClickListener(v -> {
            String a = CustomColors.normalize(accentRef[0].getText().toString());
            String b = CustomColors.normalize(bgRef[0].getText().toString());
            if (a == null || b == null) {
                Toast.makeText(this, "Enter valid #RRGGBB hex codes", Toast.LENGTH_SHORT).show();
                return;
            }
            libraryStore.setCustomAccent(a);
            libraryStore.setCustomBackground(b);
            applyTheme();
        });
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(40));
        lp.topMargin = dp(10);
        box.addView(apply, lp);
        return box;
    }

    private EditText customColorTile(
        LinearLayout parent, String name, String role, String value,
        boolean isAccent, View[] chipViews, Button[] applyRef
    ) {
        LinearLayout tile = new LinearLayout(this);
        tile.setOrientation(LinearLayout.VERTICAL);
        tile.setPadding(dp(10), dp(10), dp(10), dp(10));
        tile.setBackground(roundedBg(surface2Color, 14, dividerColor, 1));

        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        View swatch = new View(this);
        int safeCol = CustomColors.parse(value, isAccent ? CustomColors.DEFAULT_ACCENT : CustomColors.DEFAULT_BACKGROUND);
        swatch.setBackground(roundedBg(safeCol, 999, Color.argb(80, 255, 255, 255), 2));
        LinearLayout.LayoutParams swLp = new LinearLayout.LayoutParams(dp(28), dp(28));
        swLp.setMarginEnd(dp(8));
        swatch.setContentDescription("Pick " + name.toLowerCase(java.util.Locale.US) + " color");
        head.addView(swatch, swLp);
        LinearLayout meta = new LinearLayout(this);
        meta.setOrientation(LinearLayout.VERTICAL);
        meta.addView(label(name, 12, true, textPrimary));
        meta.addView(label(role, 9, false, textSecondary));
        head.addView(meta);
        tile.addView(head);
        tile.addView(spacer(7));

        EditText field = cloudStreamField("#RRGGBB", value);
        field.setContentDescription(name + " color code");
        field.setGravity(Gravity.CENTER);
        field.setInputType(android.text.InputType.TYPE_CLASS_TEXT
            | android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        field.addTextChangedListener(new android.text.TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}
            @Override public void afterTextChanged(android.text.Editable text) {
                String hex = CustomColors.normalize(text.toString());
                if (hex != null) {
                    int parsed = Color.parseColor(hex);
                    swatch.setBackground(roundedBg(parsed, 999, Color.argb(80, 255, 255, 255), 2));
                    if (isAccent && applyRef != null && applyRef[0] != null) {
                        applyRef[0].setBackground(roundedBg(parsed, 12, 0, 0));
                        applyRef[0].setTextColor(CustomColors.textOn(parsed));
                    } else if (!isAccent) {
                        updateDerivedShadeChips(chipViews, hex);
                    }
                }
            }
        });
        tile.addView(field, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        swatch.setOnClickListener(v -> showColorPicker(name, field));

        LinearLayout.LayoutParams tileLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        if (isAccent) tileLp.setMarginEnd(dp(8));
        parent.addView(tile, tileLp);
        return field;
    }

    private void updateDerivedShadeChips(View[] chips, String bgHex) {
        int bg = CustomColors.parse(bgHex, CustomColors.DEFAULT_BACKGROUND);
        boolean dark = CustomColors.isDark(bg);
        int toward = dark ? Color.WHITE : Color.BLACK;
        int[] cols = {
            bg,
            CustomColors.mix(bg, toward, 0.06f),
            CustomColors.mix(bg, toward, 0.12f),
            dark ? Color.parseColor("#F2F3F7") : Color.parseColor("#16181C")
        };
        for (int i = 0; i < chips.length && i < cols.length; i++) {
            if (chips[i] != null) chips[i].setBackground(roundedBg(cols[i], 4, Color.argb(55, 255, 255, 255), 1));
        }
    }

    private static final String[] COLOR_PRESETS = {
        "#7C4DEE", "#E60A15", "#1E88E5", "#00BFA5", "#FFB300", "#1C1C22", "#000000", "#FFFFFF"
    };

    private void showColorPicker(String name, EditText target) {
        String start = CustomColors.normalize(target.getText().toString());
        final String[] chosen = {start != null ? start : CustomColors.DEFAULT_ACCENT};

        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(14), dp(8), dp(14), 0);
        LinearLayout hexBanner = new LinearLayout(this);
        hexBanner.setOrientation(LinearLayout.HORIZONTAL);
        hexBanner.setGravity(Gravity.CENTER_VERTICAL);
        hexBanner.setPadding(dp(10), dp(6), dp(10), dp(6));
        hexBanner.setBackground(roundedBg(surface2Color, 13, dividerColor, 1));
        View liveDot = new View(this);
        LinearLayout.LayoutParams ldLp = new LinearLayout.LayoutParams(dp(24), dp(24));
        ldLp.setMarginEnd(dp(9));
        hexBanner.addView(liveDot, ldLp);
        EditText hexField = new EditText(this);
        hexField.setText(chosen[0]);
        hexField.setTextSize(13.5f);
        hexField.setTextColor(textPrimary);
        hexField.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        hexField.setBackground(null);
        hexField.setSingleLine(true);
        hexField.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        hexField.setContentDescription("Hex color code");
        hexBanner.addView(hexField, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        box.addView(hexBanner, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        box.addView(spacer(8));

        final boolean[] updatingFromPicker = {false};
        Runnable showPreview = () -> {
            int color = CustomColors.parse(chosen[0], CustomColors.DEFAULT_ACCENT);
            liveDot.setBackground(roundedBg(color, 999, Color.argb(80, 255, 255, 255), 2));
            if (!chosen[0].equalsIgnoreCase(hexField.getText().toString())) {
                updatingFromPicker[0] = true;
                hexField.setText(chosen[0]);
                hexField.setSelection(chosen[0].length());
                updatingFromPicker[0] = false;
            }
        };
        showPreview.run();

        ColorPickerView picker = new ColorPickerView(this, CustomColors.parse(chosen[0], CustomColors.DEFAULT_ACCENT), color -> {
            chosen[0] = String.format(java.util.Locale.US, "#%06X", color & 0xFFFFFF);
            showPreview.run();
        });
        hexField.addTextChangedListener(new android.text.TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}
            @Override public void afterTextChanged(android.text.Editable text) {
                if (updatingFromPicker[0]) return;
                String norm = CustomColors.normalize(text.toString());
                if (norm != null) {
                    chosen[0] = norm;
                    int parsed = Color.parseColor(norm);
                    liveDot.setBackground(roundedBg(parsed, 999, Color.argb(80, 255, 255, 255), 2));
                    picker.setColor(parsed);
                }
            }
        });
        box.addView(picker, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(220)));

        TextView quickLbl = label("QUICK SWATCHES", 10, true, textSecondary);
        quickLbl.setLetterSpacing(0.06f);
        quickLbl.setPadding(0, dp(6), 0, dp(2));
        box.addView(quickLbl);

        LinearLayout presets = new LinearLayout(this);
        for (String hex : COLOR_PRESETS) {
            View dot = new View(this);
            dot.setBackground(roundedBg(Color.parseColor(hex), 16, textSecondary, 1));
            dot.setContentDescription("Use " + hex);
            dot.setOnClickListener(v -> {
                chosen[0] = hex;
                picker.setColor(Color.parseColor(hex));
                showPreview.run();
            });
            FrameLayout cell = new FrameLayout(this);
            cell.addView(dot, new FrameLayout.LayoutParams(dp(28), dp(28), Gravity.CENTER));
            presets.addView(cell, new LinearLayout.LayoutParams(0, dp(40), 1f));
        }
        box.addView(presets);

        ScrollView scroll = new ScrollView(this);
        scroll.addView(box);
        new AlertDialog.Builder(this)
            .setTitle(name + " color")
            .setView(scroll)
            .setPositiveButton("Use color", (d, w) -> target.setText(chosen[0]))
            .setNegativeButton("Cancel", null)
            .show();
    }

    private void applyMaterialYouColors() {
        bgColor = getColor(darkMode ? android.R.color.system_neutral1_900 : android.R.color.system_neutral1_10);
        surfaceColor = getColor(darkMode ? android.R.color.system_neutral1_800 : android.R.color.system_neutral1_50);
        surface2Color = getColor(darkMode ? android.R.color.system_neutral2_700 : android.R.color.system_neutral2_100);
        textPrimary = getColor(darkMode ? android.R.color.system_neutral1_50 : android.R.color.system_neutral1_900);
        textSecondary = getColor(darkMode ? android.R.color.system_neutral2_200 : android.R.color.system_neutral2_700);
        accentColor = getColor(darkMode ? android.R.color.system_accent1_500 : android.R.color.system_accent1_600);
        accentContainerColor = getColor(darkMode ? android.R.color.system_accent2_700 : android.R.color.system_accent1_100);
        onAccentContainerColor = getColor(darkMode ? android.R.color.system_accent1_100 : android.R.color.system_accent1_900);
    }

    private void renderCloudStreamPage() {
        final CloudstreamRepoStore consent = CloudstreamRepoStore.getInstance(this);
        if (!consent.hasUserConsent()) {
            LinearLayout card = settingsCard();
            card.addView(label("Before you start", 15, true, textPrimary));
            TextView warning = label("CloudStream extensions are third-party code. They run inside this app and can read its data. Only add repositories you trust.",
                12, false, textSecondary);
            warning.setPadding(0, dp(6), 0, dp(12));
            card.addView(warning);
            Button accept = primaryRoundedButton("I understand, continue");
            accept.setBackground(pressable(roundedBg(accentColor, 999, 0, 0)));
            accept.setOnClickListener(v -> {
                consent.setUserConsent(true);
                renderActiveTab();
            });
            card.addView(accept, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(42)));
            bodyContainer.addView(card);
            return;
        }

        if (cloudStreamBusy || !cloudStreamStatusMessage.isEmpty()) {
            LinearLayout status = settingsCard();
            status.setOrientation(LinearLayout.HORIZONTAL);
            status.setGravity(Gravity.CENTER_VERTICAL);
            if (cloudStreamBusy) {
                ProgressBar spinner = new ProgressBar(this);
                spinner.setIndeterminateTintList(android.content.res.ColorStateList.valueOf(accentColor));
                status.addView(spinner, new LinearLayout.LayoutParams(dp(22), dp(22)));
            }
            TextView message = label(cloudStreamStatusMessage, 12, false, textPrimary);
            message.setPadding(cloudStreamBusy ? dp(10) : 0, 0, 0, 0);
            status.addView(message, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            bodyContainer.addView(status, cardSpacing());
        }

        if (cloudStreamRepo == null) renderCloudStreamRepos();
        else renderCloudStreamExtensions();
    }

    private LinearLayout.LayoutParams cardSpacing() {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(0, 0, 0, dp(8));
        return lp;
    }

    private interface CloudStreamTask { String run() throws Exception; }

    /** Runs repository or extension work off the main thread and reports the outcome. */
    private void runCloudStreamTask(String progress, String dialogTitle, CloudStreamTask task) {
        if (cloudStreamBusy) return;
        cloudStreamBusy = true;
        cloudStreamStatusMessage = progress;
        renderActiveTab();
        safeExec(() -> {
            String result;
            try {
                result = task.run();
            } catch (Throwable t) {
                result = "Failed: " + (t.getMessage() != null ? t.getMessage() : t.getClass().getSimpleName());
            }
            final String message = result;
            main.post(() -> {
                cloudStreamBusy = false;
                cloudStreamStatusMessage = message;
                syncExtensionAddons();
                client.expireCached();
                if (isFinishing() || isDestroyed()) return;
                reloadAddonsAndRender();
                if ("settings".equals(activeTab) && "cloudstream".equals(settingsPage)) renderActiveTab();
                if (dialogTitle != null) {
                    new AlertDialog.Builder(this)
                        .setTitle(dialogTitle)
                        .setMessage(message)
                        .setPositiveButton("OK", null)
                        .show();
                }
            });
        });
    }

    /** Extensions only reveal a settings screen once loaded, so ask in the background. */
    private void findCloudStreamSettings() {
        if (cloudStreamSettingsLookup) return;
        cloudStreamSettingsLookup = true;
        safeExec(() -> {
            java.util.Set<String> found = null;
            try {
                found = app.tubestream.extension.cloudstream.CloudStreamBridge.extensionsWithSettings();
            } catch (Throwable ignored) {
            }
            final java.util.Set<String> result = found;
            main.post(() -> {
                cloudStreamSettingsLookup = false;
                if (result == null || result.equals(cloudStreamWithSettings)) return;
                cloudStreamWithSettings = result;
                if (isFinishing() || isDestroyed()) return;
                if ("settings".equals(activeTab) && ("cloudstream".equals(settingsPage) || "addons".equals(settingsPage))) {
                    renderActiveTab();
                }
            });
        });
    }

    private void applyCloudStreamExtensionSettings() {
        final String name = cloudStreamSettingsOpened;
        if (name == null) return;
        cloudStreamSettingsOpened = null;
        app.tubestream.extension.cloudstream.CloudStreamBridge.setActivity(this);
        runCloudStreamTask("Applying settings…", null, () -> {
            app.tubestream.extension.cloudstream.CloudStreamBridge.reloadExtension(name);
            return "";
        });
    }

    private void openCloudStreamRepo(String url) {
        cloudStreamRepo = url;
        cloudStreamQuery = "";
        cloudStreamType = "";
        cloudStreamLanguage = "";
        cloudStreamStatusMessage = cloudStreamBusy ? cloudStreamStatusMessage : "";
        renderActiveTab();
        if (mainScroll != null) mainScroll.scrollTo(0, 0);
    }

    /** CloudStream's "Extensions" screen: repositories, a download bar and "Add repository". */
    private void renderCloudStreamRepos() {
        List<app.tubestream.extension.cloudstream.CloudStreamRepository> repos =
            app.tubestream.extension.cloudstream.CloudStreamBridge.repositories();
        bodyContainer.addView(compactSectionHead("Repositories", String.valueOf(repos.size()), true));
        if (repos.isEmpty()) {
            LinearLayout empty = settingsCard();
            empty.addView(label("No sites are installed by default. Add a repository, then download extensions from it.",
                12, false, textSecondary));
            bodyContainer.addView(empty, cardSpacing());
        }
        for (app.tubestream.extension.cloudstream.CloudStreamRepository repo : repos) {
            LinearLayout row = cloudStreamRow();
            row.addView(cloudStreamAvatar(repo.getName()));
            LinearLayout text = cloudStreamRowText(row);
            TextView nameTv = label(repo.getName(), 14, true, textPrimary);
            nameTv.setSingleLine(true);
            nameTv.setEllipsize(TextUtils.TruncateAt.END);
            text.addView(nameTv);
            TextView url = label(AddonStore.redactForDisplay(repo.getUrl()), 10, false, textSecondary);
            url.setTypeface(Typeface.MONOSPACE);
            url.setSingleLine(true);
            url.setEllipsize(TextUtils.TruncateAt.END);
            url.setPadding(0, dp(2), 0, 0);
            text.addView(url);

            Button delete = dangerPillButton("Delete");
            delete.setOnClickListener(v -> new AlertDialog.Builder(this)
                .setTitle("Delete repository?")
                .setMessage("Extensions downloaded from \"" + repo.getName() + "\" stay until you delete them.")
                .setPositiveButton("Delete", (d, w) -> runCloudStreamTask("Deleting…", null, () -> {
                    app.tubestream.extension.cloudstream.CloudStreamBridge.removeRepository(repo.getUrl());
                    return "Repository deleted.";
                }))
                .setNegativeButton("Cancel", null)
                .show());
            LinearLayout.LayoutParams delLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(30));
            delLp.rightMargin = dp(4);
            row.addView(delete, delLp);

            ImageView chev = new ImageView(this);
            chev.setImageDrawable(UiIcons.get("chevron", textSecondary));
            row.addView(chev, new LinearLayout.LayoutParams(dp(16), dp(16)));

            row.setOnClickListener(v -> openCloudStreamRepo(repo.getUrl()));
            bodyContainer.addView(row, cardSpacing());
        }

        Button add = primaryRoundedButton("+  Add repository");
        add.setBackground(pressable(roundedBg(accentColor, 999, 0, 0)));
        add.setTextSize(13f);
        add.setEnabled(!cloudStreamBusy);
        add.setOnClickListener(v -> showAddCloudStreamRepoDialog());
        LinearLayout.LayoutParams addLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(44));
        addLp.setMargins(0, dp(4), 0, dp(8));
        bodyContainer.addView(add, addLp);
        if (!repos.isEmpty()) {
            Button refresh = tintedPillButton("Refresh repositories", accentColor);
            refresh.setTextSize(13f);
            refresh.setEnabled(!cloudStreamBusy);
            refresh.setOnClickListener(v -> runCloudStreamTask("Refreshing repositories…", null,
                app.tubestream.extension.cloudstream.CloudStreamBridge::refreshRepositories));
            LinearLayout.LayoutParams refLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(41));
            refLp.bottomMargin = dp(4);
            bodyContainer.addView(refresh, refLp);
        }
        renderCloudStreamStorageBar();
    }

    private View cloudStreamAvatar(String name) {
        FrameLayout box = new FrameLayout(this);
        GradientDrawable gd = new GradientDrawable(
            GradientDrawable.Orientation.TL_BR,
            new int[]{
                softTint(accentColor, darkMode ? 96 : 64),
                softTint(Color.rgb(56, 189, 248), darkMode ? 60 : 42)
            }
        );
        gd.setCornerRadius(dp(13));
        gd.setStroke(dp(1), softTint(darkMode ? Color.WHITE : Color.BLACK, darkMode ? 44 : 26));
        box.setBackground(gd);
        TextView initial = label(name == null || name.isEmpty() ? "?" : name.substring(0, 1).toUpperCase(Locale.US),
            16, true, darkMode ? Color.WHITE : textPrimary);
        initial.setGravity(Gravity.CENTER);
        box.addView(initial, new FrameLayout.LayoutParams(dp(42), dp(42)));
        box.setLayoutParams(new LinearLayout.LayoutParams(dp(42), dp(42)));
        return box;
    }

    private void showAddCloudStreamRepoDialog() {
        final EditText input = cloudStreamField("Repository URL", cloudStreamDraftRepoUrl);
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        LinearLayout box = new LinearLayout(this);
        box.setPadding(dp(20), dp(8), dp(20), 0);
        box.addView(input, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        new AlertDialog.Builder(this)
            .setTitle("Add repository")
            .setView(box)
            .setPositiveButton("Add", (d, w) -> {
                String url = input.getText().toString().trim();
                if (url.isEmpty()) return;
                cloudStreamDraftRepoUrl = url;
                runCloudStreamTask("Reading repository…", null, () -> {
                    String message = app.tubestream.extension.cloudstream.CloudStreamBridge.addRepository(url);
                    if (!message.startsWith("Could not")) cloudStreamDraftRepoUrl = "";
                    return message;
                });
            })
            .setNegativeButton("Cancel", null)
            .show();
    }

    private void renderCloudStreamStorageBar() {
        int downloaded = 0, disabled = 0;
        Set<String> have = new HashSet<>();
        for (CloudStreamExtension e : app.tubestream.extension.cloudstream.CloudStreamBridge.installedExtensions()) {
            have.add(e.getInternalName());
            if (e.getEnabled()) downloaded++;
            else disabled++;
        }
        int missing = 0;
        for (CloudStreamExtension e : app.tubestream.extension.cloudstream.CloudStreamBridge.availableExtensions()) {
            if (!have.contains(e.getInternalName())) missing++;
        }
        int total = downloaded + disabled + missing;

        bodyContainer.addView(compactSectionHead("Overview", null, false));
        LinearLayout card = settingsCard();

        LinearLayout top = new LinearLayout(this);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);
        top.addView(label("Extensions", 15, true, textPrimary),
            new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        top.addView(label(total + " total", 11, true, textSecondary));
        card.addView(top);

        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        int[] counts = {downloaded, disabled, missing};
        int[] colors = {accentColor, statusAmberDot(), Color.rgb(107, 114, 128)};
        for (int i = 0; i < 3; i++) {
            if (counts[i] == 0) continue;
            View part = new View(this);
            part.setBackgroundColor(colors[i]);
            bar.addView(part, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, counts[i]));
        }
        bar.setBackground(roundedBg(subtleInnerFill(), 999, dividerColor, 1));
        bar.setClipToOutline(true);
        LinearLayout.LayoutParams barLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(9));
        barLp.setMargins(0, dp(10), 0, dp(12));
        card.addView(bar, barLp);

        LinearLayout stats = new LinearLayout(this);
        stats.setOrientation(LinearLayout.HORIZONTAL);
        stats.addView(cloudStreamStatBox(downloaded, "Downloaded", readableAccentColor()), statCellLp(0, 3));
        stats.addView(cloudStreamStatBox(disabled, "Disabled", statusAmberDot()), statCellLp(3, 3));
        stats.addView(cloudStreamStatBox(missing, "Not downloaded", Color.rgb(107, 114, 128)), statCellLp(3, 0));
        LinearLayout.LayoutParams statsLp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        );
        statsLp.bottomMargin = dp(12);
        card.addView(stats, statsLp);

        LinearLayout openBtn = new LinearLayout(this);
        openBtn.setOrientation(LinearLayout.HORIZONTAL);
        openBtn.setGravity(Gravity.CENTER_VERTICAL);
        openBtn.setPadding(dp(12), dp(0), dp(10), dp(0));
        openBtn.setBackground(pressable(roundedBg(
            softTint(accentColor, darkMode ? 44 : 26),
            12,
            softTint(accentColor, darkMode ? 96 : 64),
            1
        )));
        openBtn.addView(label("View downloaded", 12, true, readableAccentColor()),
            new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        ImageView chev = new ImageView(this);
        chev.setImageDrawable(UiIcons.get("chevron", readableAccentColor()));
        openBtn.addView(chev, new LinearLayout.LayoutParams(dp(15), dp(15)));
        openBtn.setOnClickListener(v -> openCloudStreamRepo(""));
        card.addView(openBtn, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(38)));

        bodyContainer.addView(card, cardSpacing());
    }

    private View cloudStreamStatBox(int value, String caption, int dotColor) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setBackground(roundedBg(subtleInnerFill(), 12, dividerColor, 1));
        box.setPadding(dp(9), dp(8), dp(9), dp(8));

        LinearLayout numRow = new LinearLayout(this);
        numRow.setOrientation(LinearLayout.HORIZONTAL);
        numRow.setGravity(Gravity.CENTER_VERTICAL);
        View dot = new View(this);
        dot.setBackground(roundedBg(dotColor, 999, 0, 0));
        LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(dp(7), dp(7));
        dlp.rightMargin = dp(5);
        numRow.addView(dot, dlp);
        TextView num = label(String.valueOf(value), 16, true, textPrimary);
        num.setIncludeFontPadding(false);
        numRow.addView(num);
        box.addView(numRow);

        TextView lbl = label(caption, 10, false, textSecondary);
        lbl.setSingleLine(true);
        lbl.setEllipsize(TextUtils.TruncateAt.END);
        lbl.setPadding(0, dp(2), 0, 0);
        box.addView(lbl);
        return box;
    }

    /** One repository's extensions, or everything downloaded. */
    private void renderCloudStreamExtensions() {
        final boolean downloadedView = cloudStreamRepo.isEmpty();
        findCloudStreamSettings();
        List<CloudStreamExtension> available =
            app.tubestream.extension.cloudstream.CloudStreamBridge.availableExtensions();
        final List<CloudStreamExtension> all = new ArrayList<>();
        String title = "Downloaded";
        if (downloadedView) {
            for (CloudStreamExtension mine : app.tubestream.extension.cloudstream.CloudStreamBridge.installedExtensions()) {
                // The repository's copy knows about newer versions and newer details
                CloudStreamExtension shown = mine;
                for (CloudStreamExtension candidate : available) {
                    if (candidate.getInternalName().equals(mine.getInternalName())
                            && candidate.getRepositoryUrl().equals(mine.getRepositoryUrl())) shown = candidate;
                }
                all.add(shown);
            }
        } else {
            title = "Repository";
            for (app.tubestream.extension.cloudstream.CloudStreamRepository repo :
                    app.tubestream.extension.cloudstream.CloudStreamBridge.repositories()) {
                if (repo.getUrl().equals(cloudStreamRepo)) title = repo.getName();
            }
            for (CloudStreamExtension e : available) {
                if (cloudStreamRepo.equals(e.getRepositoryUrl())) all.add(e);
            }
        }
        Collections.sort(all, (x, y) -> x.getName().compareToIgnoreCase(y.getName()));

        if (headerTitle != null) headerTitle.setText(title);
        if (headerSubtitle != null) {
            headerSubtitle.setText(downloadedView ? "Installed extensions" : "CloudStream repository");
            headerSubtitle.setVisibility(View.VISIBLE);
        }

        final List<CloudStreamExtension> updates = new ArrayList<>();
        final List<CloudStreamExtension> missing = new ArrayList<>();
        for (CloudStreamExtension e : all) {
            if (hasCloudStreamUpdate(e)) updates.add(e);
            if (!e.getInstalled()) missing.add(e);
        }
        if (topBarAction != null && (!updates.isEmpty() || !missing.isEmpty())) {
            final boolean updating = !updates.isEmpty();
            topBarAction.setText(updating ? "Update all (" + updates.size() + ")" : "Download all");
            topBarAction.setTextColor(readableAccentColor());
            topBarAction.setBackground(pressable(roundedBg(
                softTint(accentColor, darkMode ? 52 : 30),
                999,
                softTint(accentColor, darkMode ? 115 : 75),
                1
            )));
            topBarAction.setEnabled(!cloudStreamBusy);
            topBarAction.setAlpha(cloudStreamBusy ? 0.6f : 1f);
            topBarAction.setOnClickListener(v -> confirmCloudStreamDownload(updating ? updates : missing, updating));
            topBarAction.setVisibility(View.VISIBLE);
        }

        if (all.isEmpty()) {
            LinearLayout empty = settingsCard();
            empty.addView(label(downloadedView ? "Nothing downloaded yet." : "No extensions found in this repository.",
                13, false, textSecondary));
            bodyContainer.addView(empty, cardSpacing());
            return;
        }

        EditText[] searchRef = new EditText[1];
        View searchBox = searchFieldBox("Search extensions", cloudStreamQuery, searchRef);
        final EditText search = searchRef[0];
        bodyContainer.addView(searchBox, cardSpacing());

        final LinearLayout chips = new LinearLayout(this);
        final LinearLayout list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        Set<String> types = new java.util.TreeSet<>();
        Set<String> languages = new java.util.TreeSet<>();
        for (CloudStreamExtension e : all) {
            types.addAll(e.getTvTypes());
            if (!e.getLanguage().isEmpty()) languages.add(e.getLanguage());
        }
        final int[] limit = {30};
        final Runnable[] fill = new Runnable[1];
        fill[0] = () -> {
            list.removeAllViews();
            chips.removeAllViews();
            if (languages.size() > 1) {
                chips.addView(filterChipPill(
                    cloudStreamLanguage.isEmpty() ? "All languages" : cloudStreamLanguageName(cloudStreamLanguage),
                    !cloudStreamLanguage.isEmpty(),
                    () -> pickCloudStreamLanguage(languages, () -> {
                        limit[0] = 30;
                        fill[0].run();
                    })
                ));
            }
            for (String type : types) {
                boolean on = type.equals(cloudStreamType);
                chips.addView(filterChipPill(type, on, () -> {
                    cloudStreamType = on ? "" : type;
                    limit[0] = 30;
                    fill[0].run();
                }));
            }
            String query = cloudStreamQuery.trim().toLowerCase(Locale.US);
            int matches = 0;
            for (CloudStreamExtension e : all) {
                if (!query.isEmpty() && !(e.getName() + " " + e.getDescription()).toLowerCase(Locale.US).contains(query)) continue;
                if (!cloudStreamType.isEmpty() && !e.getTvTypes().contains(cloudStreamType)) continue;
                if (!cloudStreamLanguage.isEmpty() && !cloudStreamLanguage.equals(e.getLanguage())) continue;
                if (++matches <= limit[0]) list.addView(cloudStreamExtensionRow(e), cardSpacing());
            }
            if (matches == 0) {
                LinearLayout empty = settingsCard();
                TextView tv = label("No extensions match your search.", 12, false, textSecondary);
                tv.setGravity(Gravity.CENTER);
                empty.addView(tv);
                list.addView(empty);
            }
            if (matches > limit[0]) {
                Button more = tintedPillButton("Show more (" + (matches - limit[0]) + ")", accentColor);
                more.setOnClickListener(v -> {
                    limit[0] += 30;
                    fill[0].run();
                });
                list.addView(more, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(40)));
            }
        };
        if (!types.isEmpty() || languages.size() > 1) {
            HorizontalScrollView scroll = new HorizontalScrollView(this);
            scroll.setHorizontalScrollBarEnabled(false);
            scroll.addView(chips);
            bodyContainer.addView(scroll, cardSpacing());
        }
        bodyContainer.addView(list);
        search.addTextChangedListener(new android.text.TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {
                cloudStreamQuery = s.toString();
                limit[0] = 30;
                fill[0].run();
            }
            @Override public void afterTextChanged(android.text.Editable s) {}
        });
        fill[0].run();
    }

    private String cloudStreamLanguageName(String code) {
        String name = new Locale(code).getDisplayLanguage(Locale.US);
        return name.isEmpty() ? code : name;
    }

    private void pickCloudStreamLanguage(Set<String> codes, Runnable after) {
        final List<String> values = new ArrayList<>();
        values.add("");
        values.addAll(codes);
        String[] names = new String[values.size()];
        for (int i = 0; i < names.length; i++) {
            names[i] = i == 0 ? "All languages" : cloudStreamLanguageName(values.get(i));
        }
        new AlertDialog.Builder(this)
            .setTitle("Language")
            .setItems(names, (d, which) -> {
                cloudStreamLanguage = values.get(which);
                after.run();
            })
            .show();
    }

    private interface NuvioPluginTask { String run() throws Exception; }

    private void runNuvioPluginTask(String progress, NuvioPluginTask task) {
        if (nuvioPluginBusy) return;
        nuvioPluginBusy = true;
        nuvioPluginStatusMessage = progress;
        renderActiveTab();
        safeExec(() -> {
            String result;
            try {
                result = task.run();
            } catch (Throwable t) {
                result = "Failed: " + (t.getMessage() != null ? t.getMessage() : t.getClass().getSimpleName());
            }
            final String message = result;
            main.post(() -> {
                nuvioPluginBusy = false;
                nuvioPluginStatusMessage = message;
                if (isFinishing() || isDestroyed()) return;
                reloadAddonsAndRender();
                if ("settings".equals(activeTab) && "nuvio_plugins".equals(settingsPage)) {
                    renderActiveTab();
                }
            });
        });
    }

    private void openNuvioPluginRepo(String manifestUrl) {
        nuvioPluginRepo = manifestUrl;
        nuvioPluginQuery = "";
        renderActiveTab();
        if (mainScroll != null) mainScroll.scrollTo(0, 0);
    }

    private void copyPluginManifestUrl(String url, String name) {
        ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
        if (cm != null) {
            cm.setPrimaryClip(ClipData.newPlainText("Plugin manifest URL", url));
        }
        Toast.makeText(this, "Copied " + name + " manifest URL", Toast.LENGTH_SHORT).show();
    }

    private void renderNuvioPluginsPage() {
        final NuvioPluginStore store = NuvioPluginStore.getInstance(this);
        if (!store.hasUserConsent()) {
            nuvioPluginRepo = null;
            LinearLayout card = settingsCard();
            card.addView(label("Before you enable plugins", 15, true, textPrimary));
            TextView warning = label(
                "Plugins are third-party JavaScript scrapers that run inside an isolated on-demand sandbox within TubeStream. " +
                "Only HTTPS requests to public servers are allowed (local network access is blocked), and the engine closes immediately after fetching streams. " +
                "Only add manifest.json links you trust.",
                12, false, textSecondary
            );
            warning.setPadding(0, dp(6), 0, dp(12));
            warning.setLineSpacing(dp(2), 1f);
            card.addView(warning);
            Button accept = primaryRoundedButton("I understand, continue");
            accept.setBackground(pressable(roundedBg(accentColor, 999, 0, 0)));
            accept.setOnClickListener(v -> {
                store.setUserConsent(true);
                if (!store.getRepos().isEmpty()) {
                    NuvioPluginBridge.ensureRegisteredInAddonStore(this);
                    reloadAddonsAndRender();
                }
                renderActiveTab();
            });
            card.addView(accept, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(42)));
            bodyContainer.addView(card, cardSpacing());
            return;
        }

        // Level 2: Scoped providers view for a single repository
        if (nuvioPluginRepo != null) {
            NuvioRepo selected = null;
            for (NuvioRepo r : store.getRepos()) {
                if (nuvioPluginRepo.equals(r.getManifestUrl())) {
                    selected = r;
                    break;
                }
            }
            if (selected == null) {
                nuvioPluginRepo = null;
            } else {
                renderPluginRepoProviders(store, selected);
                return;
            }
        }

        // Track new status messages so dismissed banners reappear only for fresh results
        if (!nuvioPluginStatusMessage.equals(nuvioPluginLastBannerMsg)) {
            nuvioPluginLastBannerMsg = nuvioPluginStatusMessage;
            nuvioPluginBannerDismissed = false;
        }
        if (nuvioPluginBusy) {
            LinearLayout status = settingsCard();
            status.setOrientation(LinearLayout.HORIZONTAL);
            status.setGravity(Gravity.CENTER_VERTICAL);
            ProgressBar spinner = new ProgressBar(this);
            spinner.setIndeterminateTintList(ColorStateList.valueOf(accentColor));
            status.addView(spinner, new LinearLayout.LayoutParams(dp(22), dp(22)));
            TextView msg = label(nuvioPluginStatusMessage, 12, false, textPrimary);
            msg.setPadding(dp(10), 0, 0, 0);
            status.addView(msg, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            bodyContainer.addView(status, cardSpacing());
        } else if (!nuvioPluginStatusMessage.isEmpty() && !nuvioPluginBannerDismissed) {
            LinearLayout banner = new LinearLayout(this);
            banner.setOrientation(LinearLayout.HORIZONTAL);
            banner.setGravity(Gravity.CENTER_VERTICAL);
            banner.setPadding(dp(12), dp(10), dp(8), dp(10));
            banner.setBackground(roundedBg(
                softTint(statusAmberDot(), darkMode ? 34 : 26),
                15,
                softTint(statusAmberDot(), darkMode ? 88 : 68),
                1
            ));
            ImageView icon = new ImageView(this);
            icon.setImageDrawable(UiIcons.get("alert", statusAmberText()));
            LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(dp(15), dp(15));
            ilp.rightMargin = dp(8);
            banner.addView(icon, ilp);
            TextView msg = label(nuvioPluginStatusMessage, 11, false, statusAmberText());
            banner.addView(msg, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            FrameLayout close = new FrameLayout(this);
            close.setContentDescription("Dismiss");
            close.setBackground(pressable(roundedBg(softTint(Color.WHITE, 20), 8, 0, 0)));
            TextView x = label("×", 14, true, statusAmberText());
            x.setGravity(Gravity.CENTER);
            close.addView(x, new FrameLayout.LayoutParams(dp(24), dp(24), Gravity.CENTER));
            close.setOnClickListener(v -> {
                nuvioPluginBannerDismissed = true;
                renderActiveTab();
            });
            LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(dp(24), dp(24));
            clp.leftMargin = dp(8);
            banner.addView(close, clp);
            bodyContainer.addView(banner, cardSpacing());
        }

        renderPluginOverview(store);
        renderPluginAddRepo(store);
        renderPluginRepos(store);
    }

    private String testingProviderKey;
    private final Map<String, List<String>> providerTestResults = new HashMap<>();

    private void renderPluginOverview(NuvioPluginStore store) {
        int repoCount = store.getRepos().size();
        int providerCount = 0;
        for (NuvioRepo r : store.getRepos()) providerCount += r.getScrapers().size();

        bodyContainer.addView(compactSectionHead("Overview", null, true));
        LinearLayout card = settingsCard();

        LinearLayout chips = new LinearLayout(this);
        chips.setOrientation(LinearLayout.HORIZONTAL);
        chips.setPadding(0, 0, 0, dp(12));
        chips.addView(statusBadgeChip(repoCount + (repoCount == 1 ? " repo" : " repos"), 0, false));
        chips.addView(statusBadgeChip(providerCount + (providerCount == 1 ? " provider" : " providers"), 0, false));
        boolean pluginsOn = store.isPluginsEnabled();
        chips.addView(statusBadgeChip(
            pluginsOn ? "Plugins enabled" : "Plugins disabled",
            pluginsOn ? statusGreenText() : textSecondary,
            pluginsOn
        ));
        card.addView(chips);

        LinearLayout group = new LinearLayout(this);
        group.setOrientation(LinearLayout.VERTICAL);
        group.setBackground(roundedBg(subtleInnerFill(), 15, dividerColor, 1));
        group.setPadding(dp(12), dp(2), dp(12), dp(2));
        group.addView(pluginSwitchRow("Enable plugin providers", "Use them when searching for streams.",
            pluginsOn, on -> {
                store.setPluginsEnabled(on);
                client.expireCached();
                renderActiveTab();
            }));
        group.addView(insetDivider(0));
        group.addView(pluginSwitchRow("Group providers by repository", "In streams, show the repository name instead of each source.",
            store.isGroupByRepo(), on -> {
                store.setGroupByRepo(on);
                NuvioPluginBridge.clearAllCaches(this);
                client.expireCached();
            }));
        group.addView(insetDivider(0));
        group.addView(pluginSwitchRow("Update plugins daily", "Runs new code from the author without asking. New providers stay off.",
            store.isAutoUpdateEnabled(), store::setAutoUpdateEnabled));
        LinearLayout.LayoutParams gLp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        );
        gLp.bottomMargin = dp(11);
        card.addView(group, gLp);

        Button clear = outlineButton("Clear saved results");
        clear.setBackground(pressable(roundedBg(softTint(darkMode ? Color.WHITE : Color.BLACK, darkMode ? 18 : 12), 999, dividerColor, 1)));
        clear.setOnClickListener(v -> {
            NuvioPluginBridge.clearAllCaches(this);
            client.expireCached();
            providerTestResults.clear();
            Toast.makeText(this, "Saved test results cleared", Toast.LENGTH_SHORT).show();
        });
        card.addView(clear, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(38)));
        bodyContainer.addView(card, cardSpacing());
    }

    private void renderPluginAddRepo(NuvioPluginStore store) {
        bodyContainer.addView(compactSectionHead("Add repository", null, false));
        LinearLayout card = settingsCard();
        final EditText input = cloudStreamField("Plugin manifest URL", nuvioPluginDraftUrl);
        input.setBackground(roundedBg(subtleInnerFill(), 13, dividerColor, 1));
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        card.addView(input, cardSpacing());

        Button install = primaryRoundedButton(nuvioPluginBusy ? "Installing…" : "Install Plugin Repository");
        install.setBackground(pressable(roundedBg(accentColor, 999, 0, 0)));
        install.setTextSize(13f);
        install.setEnabled(!nuvioPluginBusy);
        install.setOnClickListener(v -> {
            String url = input.getText().toString().trim();
            if (url.isEmpty()) {
                Toast.makeText(this, "Enter a plugin repository URL.", Toast.LENGTH_SHORT).show();
                return;
            }
            nuvioPluginDraftUrl = url;
            hideKeyboard(input);
            installPluginRepo(store, url);
        });
        card.addView(install, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(42)));
        bodyContainer.addView(card, cardSpacing());
    }

    private void installPluginRepo(NuvioPluginStore store, String url) {
        runNuvioPluginTask("Installing plugin repository…", () -> {
            NuvioPluginStore.RepoOperationResult res = store.fetchAndInstallRepo(url);
            if (res.getOk()) {
                nuvioPluginDraftUrl = "";
                NuvioPluginBridge.ensureRegisteredInAddonStore(StremioActivity.this);
                client.expireCached();
            }
            return res.getMessage();
        });
    }

    private List<NuvioRepo> sortedPluginRepos(NuvioPluginStore store) {
        List<NuvioRepo> repos = new ArrayList<>(store.getRepos());
        Collections.sort(repos, (x, y) -> x.getName().compareToIgnoreCase(y.getName()));
        return repos;
    }

    private void renderPluginRepos(NuvioPluginStore store) {
        List<NuvioRepo> repos = sortedPluginRepos(store);
        bodyContainer.addView(compactSectionHead("Installed repositories", String.valueOf(repos.size()), false));
        if (repos.isEmpty()) {
            LinearLayout empty = settingsCard();
            empty.addView(label("No plugin repositories installed yet.", 14, true, textPrimary));
            empty.addView(label("Add a repository URL to find streams with its providers.", 12, false, textSecondary));
            bodyContainer.addView(empty, cardSpacing());
            return;
        }
        TextView hint = label("Tap a repository to open its providers · Long-press to copy manifest URL", 11, false, textSecondary);
        hint.setPadding(dp(4), 0, dp(4), dp(8));
        bodyContainer.addView(hint);

        for (final NuvioRepo repo : repos) {
            final int n = repo.getScrapers().size();
            final String countLabel = n + (n == 1 ? " provider" : " providers");
            LinearLayout card = settingsCard();
            card.setBackground(pressable(roundedBg(surfaceColor, 18, dividerColor, 1)));
            card.setClickable(true);
            card.setLongClickable(true);
            card.setOnClickListener(v -> openNuvioPluginRepo(repo.getManifestUrl()));
            card.setOnLongClickListener(v -> {
                v.performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS);
                copyPluginManifestUrl(repo.getManifestUrl(), repo.getName());
                return true;
            });

            LinearLayout top = new LinearLayout(this);
            top.setOrientation(LinearLayout.HORIZONTAL);
            top.setGravity(Gravity.CENTER_VERTICAL);
            LinearLayout titles = new LinearLayout(this);
            titles.setOrientation(LinearLayout.VERTICAL);
            titles.addView(label(repo.getName(), 15, true, textPrimary));
            String meta = (repo.getVersion().isEmpty() ? "" : "Version " + repo.getVersion() + " · ") + countLabel;
            TextView metaTv = label(meta, 11, false, textSecondary);
            metaTv.setPadding(0, dp(2), 0, 0);
            titles.addView(metaTv);
            top.addView(titles, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            ImageView chev = new ImageView(this);
            chev.setImageDrawable(UiIcons.get("chevron", textSecondary));
            top.addView(chev, new LinearLayout.LayoutParams(dp(17), dp(17)));
            card.addView(top);

            if (!repo.getLastError().isEmpty()) {
                TextView err = label(repo.getLastError(), 11, false, statusRedText());
                err.setPadding(0, dp(6), 0, 0);
                card.addView(err);
            }

            LinearLayout actions = new LinearLayout(this);
            actions.setOrientation(LinearLayout.HORIZONTAL);
            actions.setGravity(Gravity.END);
            LinearLayout.LayoutParams actLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            );
            actLp.topMargin = dp(10);

            Button refresh = tintedPillButton("Refresh", accentColor);
            refresh.setEnabled(!nuvioPluginBusy);
            refresh.setOnClickListener(v -> runNuvioPluginTask("Refreshing " + repo.getName() + "…", () -> {
                NuvioPluginStore.RepoOperationResult res = store.refreshRepo(repo.getManifestUrl());
                if (res.getOk()) {
                    NuvioPluginBridge.ensureRegisteredInAddonStore(StremioActivity.this);
                    client.expireCached();
                }
                return res.getMessage();
            }));
            LinearLayout.LayoutParams refLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(32));
            refLp.rightMargin = dp(7);
            actions.addView(refresh, refLp);

            Button delete = dangerPillButton("Delete");
            delete.setEnabled(!nuvioPluginBusy);
            delete.setOnClickListener(v -> new AlertDialog.Builder(this)
                .setTitle("Delete " + repo.getName() + "?")
                .setMessage("Removes " + repo.getName() + " and its " + countLabel + " from this device. You can reinstall it later using its manifest URL.")
                .setPositiveButton("Delete", (d, w) -> runNuvioPluginTask("Deleting repository…", () -> {
                    store.removeRepo(repo.getManifestUrl());
                    if (store.getRepos().isEmpty()) {
                        addonStore.removeManifestUrl(NuvioPluginBridge.VIRTUAL_MANIFEST_URL);
                    }
                    NuvioPluginBridge.clearAllCaches(StremioActivity.this);
                    client.expireCached();
                    return "Deleted " + repo.getName() + ".";
                }))
                .setNegativeButton("Cancel", null)
                .show());
            actions.addView(delete, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(32)));
            card.addView(actions, actLp);
            bodyContainer.addView(card, cardSpacing());
        }
    }

    private void renderPluginRepoProviders(NuvioPluginStore store, final NuvioRepo repo) {
        final int n = repo.getScrapers().size();
        final String countLabel = n + (n == 1 ? " provider" : " providers");
        if (headerTitle != null) headerTitle.setText(repo.getName());
        if (headerSubtitle != null) {
            headerSubtitle.setText(countLabel);
            headerSubtitle.setVisibility(View.VISIBLE);
        }

        LinearLayout banner = new LinearLayout(this);
        banner.setOrientation(LinearLayout.HORIZONTAL);
        banner.setGravity(Gravity.CENTER_VERTICAL);
        banner.setPadding(dp(13), dp(11), dp(13), dp(11));
        banner.setBackground(roundedBg(
            softTint(accentColor, darkMode ? 42 : 24),
            16,
            softTint(accentColor, darkMode ? 88 : 56),
            1
        ));
        LinearLayout bText = new LinearLayout(this);
        bText.setOrientation(LinearLayout.VERTICAL);
        bText.addView(label(repo.getName(), 14, true, textPrimary));
        String meta = (repo.getVersion().isEmpty() ? "" : "Version " + repo.getVersion() + " · ") + countLabel;
        TextView bMeta = label(meta, 11, false, readableAccentColor());
        bMeta.setPadding(0, dp(2), 0, 0);
        bText.addView(bMeta);
        banner.addView(bText, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        Button copyUrl = tintedPillButton("Copy URL", accentColor);
        copyUrl.setOnClickListener(v -> copyPluginManifestUrl(repo.getManifestUrl(), repo.getName()));
        banner.addView(copyUrl, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(32)));
        bodyContainer.addView(banner, cardSpacing());

        EditText[] searchRef = new EditText[1];
        View searchBox = searchFieldBox("Search providers in this repo", nuvioPluginQuery, searchRef);
        final EditText search = searchRef[0];
        bodyContainer.addView(searchBox, cardSpacing());

        final List<NuvioScraper> scrapers = new ArrayList<>(repo.getScrapers());
        Collections.sort(scrapers, (x, y) -> x.getName().compareToIgnoreCase(y.getName()));
        final LinearLayout list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        final Runnable fill = () -> {
            list.removeAllViews();
            String q = nuvioPluginQuery.trim().toLowerCase(Locale.US);
            int shown = 0;
            for (NuvioScraper scraper : scrapers) {
                if (!q.isEmpty() && !(scraper.getName() + " " + scraper.getDescription()).toLowerCase(Locale.US).contains(q)) continue;
                shown++;
                list.addView(pluginProviderCard(store, repo, scraper), cardSpacing());
            }
            if (shown == 0) {
                LinearLayout empty = settingsCard();
                TextView tv = label(
                    scrapers.isEmpty() ? "No providers available yet." : "No matching providers.",
                    12, false, textSecondary
                );
                tv.setGravity(Gravity.CENTER);
                empty.addView(tv);
                list.addView(empty);
            }
        };
        search.addTextChangedListener(new android.text.TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {
                nuvioPluginQuery = s.toString();
                fill.run();
            }
            @Override public void afterTextChanged(android.text.Editable s) {}
        });
        bodyContainer.addView(list);
        fill.run();
    }

    private LinearLayout pluginProviderCard(NuvioPluginStore store, NuvioRepo repo, NuvioScraper scraper) {
        LinearLayout card = settingsCard();
        final String key = repo.getManifestUrl() + "|" + scraper.getId();

        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.TOP);
        LinearLayout text = new LinearLayout(this);
        text.setOrientation(LinearLayout.VERTICAL);
        text.setPadding(0, 0, dp(10), 0);

        TextView repoTag = label(repo.getName(), 10, true, readableAccentColor());
        repoTag.setPadding(dp(7), dp(2), dp(7), dp(2));
        repoTag.setBackground(roundedBg(
            softTint(accentColor, darkMode ? 44 : 28),
            999,
            softTint(accentColor, darkMode ? 88 : 56),
            1
        ));
        LinearLayout.LayoutParams tagLp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
        );
        tagLp.bottomMargin = dp(5);
        text.addView(repoTag, tagLp);

        text.addView(label(scraper.getName(), 15, true, textPrimary));
        head.addView(text, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        final boolean[] on = { repo.getEnabled() && scraper.getEnabled() };
        final FrameLayout sw = buildSwitch(on[0]);
        sw.setOnClickListener(v -> {
            on[0] = !on[0];
            store.setProviderEnabled(repo.getManifestUrl(), scraper.getId(), on[0]);
            client.expireCached();
            renderActiveTab();
        });
        head.addView(sw, switchParams());
        card.addView(head);

        TextView desc = label(scraper.getDescription().isEmpty() ? "No description" : scraper.getDescription(),
            11, false, textSecondary);
        desc.setMaxLines(2);
        desc.setEllipsize(TextUtils.TruncateAt.END);
        desc.setPadding(0, dp(6), 0, 0);
        card.addView(desc);

        List<String> badges = new ArrayList<>();
        if (!scraper.getSupportedTypes().isEmpty()) badges.add(TextUtils.join(" | ", scraper.getSupportedTypes()));
        if (!scraper.getVersion().isEmpty()) badges.add("v" + scraper.getVersion());
        if (!scraper.getHasCachedScript()) badges.add("Not downloaded");
        card.addView(pluginBadges(badges.toArray(new String[0])));
        if (!scraper.getLastError().isEmpty()) {
            card.addView(label(scraper.getLastError(), 11, false, statusRedText()));
        }

        boolean testing = key.equals(testingProviderKey);
        Button test = tintedPillButton(testing ? "Testing…" : "Test Provider", accentColor);
        test.setEnabled(testingProviderKey == null && scraper.getHasCachedScript());
        test.setAlpha(test.isEnabled() ? 1f : 0.55f);
        test.setOnClickListener(v -> {
            testingProviderKey = key;
            providerTestResults.remove(key);
            renderActiveTab();
            safeExec(() -> {
                List<String> found;
                try {
                    found = NuvioPluginBridge.testProvider(this, repo.getManifestUrl(), scraper.getId());
                    if (found.isEmpty()) found = Collections.singletonList("No results\nThe provider ran but returned no streams.");
                } catch (Throwable t) {
                    String why = t.getMessage() != null ? t.getMessage() : t.getClass().getSimpleName();
                    found = Collections.singletonList("Error\n" + why);
                }
                final List<String> results = found;
                main.post(() -> {
                    testingProviderKey = null;
                    providerTestResults.put(key, results);
                    if (!isFinishing() && "nuvio_plugins".equals(settingsPage)) renderActiveTab();
                });
            });
        });
        LinearLayout.LayoutParams testLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(36));
        testLp.topMargin = dp(8);
        card.addView(test, testLp);

        List<String> results = providerTestResults.get(key);
        if (results != null) {
            boolean failed = results.size() == 1 && (results.get(0).startsWith("Error\n") || results.get(0).startsWith("No results\n"));
            int borderColor = failed ? softTint(Color.rgb(248, 113, 113), 80) : softTint(Color.rgb(52, 211, 153), 72);
            int headColor = failed ? statusRedText() : statusGreenText();
            LinearLayout resBox = new LinearLayout(this);
            resBox.setOrientation(LinearLayout.VERTICAL);
            resBox.setBackground(roundedBg(subtleInnerFill(), 13, borderColor, 1));
            resBox.setPadding(dp(10), dp(9), dp(10), dp(9));

            LinearLayout resHead = new LinearLayout(this);
            resHead.setOrientation(LinearLayout.HORIZONTAL);
            resHead.addView(label(failed ? "Test failed" : "Test results (" + results.size() + ")", 11, true, headColor),
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            resHead.addView(label(failed ? "ERR" : "OK", 10, true, headColor));
            LinearLayout.LayoutParams rhLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            );
            rhLp.bottomMargin = dp(5);
            resBox.addView(resHead, rhLp);

            int shownCount = Math.min(results.size(), 8);
            for (int i = 0; i < shownCount; i++) {
                if (i > 0) {
                    View sep = insetDivider(0);
                    LinearLayout.LayoutParams sLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 1);
                    sLp.setMargins(0, dp(5), 0, dp(5));
                    resBox.addView(sep, sLp);
                }
                String[] parts = results.get(i).split("\n", 2);
                resBox.addView(label(parts[0], 11, true, textPrimary));
                if (parts.length > 1) {
                    TextView link = label(parts[1], 10, false, textSecondary);
                    link.setMaxLines(failed ? 4 : 1);
                    link.setEllipsize(TextUtils.TruncateAt.END);
                    link.setPadding(0, dp(1), 0, 0);
                    resBox.addView(link);
                }
            }
            LinearLayout.LayoutParams rbLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            );
            rbLp.topMargin = dp(10);
            card.addView(resBox, rbLp);
        }
        return card;
    }

    private View pluginBadges(String... texts) {
        HorizontalScrollView scroll = new HorizontalScrollView(this);
        scroll.setHorizontalScrollBarEnabled(false);
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setPadding(0, dp(8), 0, dp(2));
        for (String text : texts) {
            TextView badge = label(text, 10, true, textPrimary);
            badge.setPadding(dp(8), dp(3), dp(8), dp(3));
            badge.setBackground(roundedBg(subtleInnerFill(), 999, dividerColor, 1));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.rightMargin = dp(6);
            row.addView(badge, lp);
        }
        scroll.addView(row);
        return scroll;
    }

    private View pluginSwitchRow(String title, String note, boolean checked,
                                 java.util.function.Consumer<Boolean> onChange) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, dp(10), 0, dp(10));
        LinearLayout text = new LinearLayout(this);
        text.setOrientation(LinearLayout.VERTICAL);
        text.setPadding(0, 0, dp(10), 0);
        text.addView(label(title, 13, true, textPrimary));
        TextView noteTv = label(note, 11, false, textSecondary);
        noteTv.setPadding(0, dp(1), 0, 0);
        text.addView(noteTv);
        row.addView(text, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        final boolean[] on = { checked };
        final FrameLayout sw = buildSwitch(checked);
        sw.setOnClickListener(v -> {
            on[0] = !on[0];
            setSwitchChecked(sw, on[0]);
            onChange.accept(on[0]);
        });
        row.addView(sw, switchParams());
        return row;
    }

    // ==================== OPTIONAL PENCARIMOVIE REFLECTION HOOK ====================
    private static final String PENCARI_MODULE_CLASS = "app.tubestream.extension.pencari.PencariMovieModule";
    private static final String PENCARI_VIRTUAL_URL = "tubestream://pencarimovie/manifest.json";

    private boolean isPencariMovieAvailable() {
        try {
            Class<?> cls = Class.forName(PENCARI_MODULE_CLASS);
            Object enabled = cls.getMethod("isFeatureEnabled").invoke(null);
            return Boolean.TRUE.equals(enabled);
        } catch (Throwable ignored) {
            return false;
        }
    }

    private String pencariMovieBadge() {
        try {
            Class<?> cls = Class.forName(PENCARI_MODULE_CLASS);
            Object badge = cls.getMethod("settingsBadge", Context.class).invoke(null, this);
            return badge instanceof String ? (String) badge : "Excluded";
        } catch (Throwable ignored) {
            return "Excluded";
        }
    }

    private void renderPencariMoviePage() {
        final boolean wasRegistered = addonStore.getManifestUrls().contains(PENCARI_VIRTUAL_URL);
        try {
            Class<?> cls = Class.forName(PENCARI_MODULE_CLASS);
            Runnable rerender = () -> {
                boolean nowRegistered = addonStore.getManifestUrls().contains(PENCARI_VIRTUAL_URL);
                if (nowRegistered != wasRegistered) {
                    reloadAddonsAndRender();
                } else {
                    renderActiveTab();
                }
            };
            cls.getMethod(
                "renderSettingsPage",
                Activity.class,
                LinearLayout.class,
                int.class, int.class, int.class, int.class, int.class, int.class,
                Runnable.class
            ).invoke(null, this, bodyContainer, bgColor, surfaceColor, surface2Color, textPrimary, textSecondary, accentColor, rerender);
        } catch (Throwable ignored) {
            LinearLayout card = settingsCard();
            card.addView(label("Built-in PencariMovie excluded", 15, true, textPrimary));
            TextView msg = label("This build does not include PencariMovieModule.", 12, false, textSecondary);
            msg.setPadding(0, dp(6), 0, 0);
            card.addView(msg);
            bodyContainer.addView(card, cardSpacing());
        }
    }

    // ==================== OPTIONAL TELEGRAM REFLECTION HOOK ====================
    private static final String TELEGRAM_MODULE_CLASS = "app.tubestream.extension.telegram.TelegramModule";
    private static final String TELEGRAM_VIRTUAL_URL = "tubestream://telegram/manifest.json";

    private String telegramBadge() {
        try {
            Class<?> cls = Class.forName(TELEGRAM_MODULE_CLASS);
            Object badge = cls.getMethod("settingsBadge", Context.class).invoke(null, this);
            return badge instanceof String ? (String) badge : "Not configured";
        } catch (Throwable ignored) {
            return "Unavailable";
        }
    }

    private void renderTelegramPage() {
        final boolean wasRegistered = addonStore.getManifestUrls().contains(TELEGRAM_VIRTUAL_URL);
        try {
            Class<?> cls = Class.forName(TELEGRAM_MODULE_CLASS);
            Runnable rerender = () -> {
                boolean nowRegistered = addonStore.getManifestUrls().contains(TELEGRAM_VIRTUAL_URL);
                if (nowRegistered != wasRegistered) {
                    reloadAddonsAndRender();
                } else {
                    renderActiveTab();
                }
            };
            cls.getMethod(
                "renderSettingsPage",
                Activity.class,
                LinearLayout.class,
                int.class, int.class, int.class, int.class, int.class, int.class,
                Runnable.class
            ).invoke(null, this, bodyContainer, bgColor, surfaceColor, surface2Color, textPrimary, textSecondary, accentColor, rerender);
        } catch (Throwable ignored) {
            LinearLayout card = settingsCard();
            card.addView(label("Telegram unavailable", 15, true, textPrimary));
            TextView msg = label("This build does not include TelegramModule.", 12, false, textSecondary);
            msg.setPadding(0, dp(6), 0, 0);
            card.addView(msg);
            bodyContainer.addView(card, cardSpacing());
        }
    }

    private boolean telegramHandledBack() {
        try {
            return (Boolean) Class.forName(TELEGRAM_MODULE_CLASS).getMethod("handleBack").invoke(null);
        } catch (Throwable ignored) {
            return false;
        }
    }

    // ==================== OPTIONAL TORRENT REFLECTION HOOK ====================
    private static final String TORRENT_MODULE_CLASS = "app.tubestream.extension.torrent.TorrentModule";

    private String torrentBadge() {
        try {
            Class<?> cls = Class.forName(TORRENT_MODULE_CLASS);
            Object badge = cls.getMethod("settingsBadge", Context.class).invoke(null, this);
            return badge instanceof String ? (String) badge : "Off";
        } catch (Throwable ignored) {
            return "Unavailable";
        }
    }

    private void renderTorrentPage() {
        final boolean wasEnabled = libraryStore.getTorrentEnabled();
        try {
            Class<?> cls = Class.forName(TORRENT_MODULE_CLASS);
            Runnable rerender = () -> {
                boolean nowEnabled = libraryStore.getTorrentEnabled();
                if (nowEnabled != wasEnabled) {
                    Toast.makeText(this, "Re-open a title's streams to refresh P2P results.", Toast.LENGTH_SHORT).show();
                }
                renderActiveTab();
            };
            cls.getMethod(
                "renderSettingsPage",
                Activity.class,
                LinearLayout.class,
                int.class, int.class, int.class, int.class, int.class, int.class,
                Runnable.class
            ).invoke(null, this, bodyContainer, bgColor, surfaceColor, surface2Color, textPrimary, textSecondary, accentColor, rerender);
        } catch (Throwable ignored) {
            LinearLayout card = settingsCard();
            card.addView(label("P2P Torrents unavailable", 15, true, textPrimary));
            TextView msg = label("This build does not include TorrentModule.", 12, false, textSecondary);
            msg.setPadding(0, dp(6), 0, 0);
            card.addView(msg);
            bodyContainer.addView(card, cardSpacing());
        }
    }

    private void renderTelegramTab() {
        try {
            Class<?> cls = Class.forName(TELEGRAM_MODULE_CLASS);
            Runnable openSettings = () -> {
                activeTab = "settings";
                openSettingsPage("telegram");
            };
            Runnable rerender = this::renderActiveTab;
            cls.getMethod(
                "renderBrowseTab",
                Activity.class,
                LinearLayout.class,
                int.class, int.class, int.class, int.class, int.class, int.class,
                Runnable.class,
                Runnable.class
            ).invoke(null, this, bodyContainer, bgColor, surfaceColor, surface2Color, textPrimary, textSecondary, accentColor, openSettings, rerender);
        } catch (Throwable ignored) {
            LinearLayout card = settingsCard();
            card.addView(label("Telegram unavailable", 15, true, textPrimary));
            TextView msg = label("This build does not include TelegramModule.", 12, false, textSecondary);
            msg.setPadding(0, dp(6), 0, 0);
            card.addView(msg);
            bodyContainer.addView(card, cardSpacing());
        }
    }

    private EditText cloudStreamField(String hint, String text) {
        EditText field = new EditText(this);
        field.setHint(hint);
        field.setText(text);
        field.setSingleLine(true);
        field.setTextSize(13f);
        field.setTextColor(textPrimary);
        field.setHintTextColor(textSecondary);
        field.setBackground(roundedBg(surface2Color, 14, 0, 0));
        field.setPadding(dp(14), dp(11), dp(14), dp(11));
        return field;
    }

    private boolean hasCloudStreamUpdate(CloudStreamExtension e) {
        return e.getInstalled() && e.getInstalledVersion() != null && e.getVersion() > e.getInstalledVersion();
    }

    private LinearLayout cloudStreamRow() {
        LinearLayout row = settingsCard();
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        return row;
    }

    private LinearLayout cloudStreamRowText(LinearLayout row) {
        LinearLayout text = new LinearLayout(this);
        text.setOrientation(LinearLayout.VERTICAL);
        text.setPadding(dp(10), 0, dp(6), 0);
        row.addView(text, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        return text;
    }

    /** The extension's own icon over its initial, which stays if there is no icon. */
    private View cloudStreamIcon(String iconUrl, String name) {
        FrameLayout box = new FrameLayout(this);
        box.setBackground(roundedBg(dividerColor, 10, 0, 0));
        TextView initial = label(name.isEmpty() ? "?" : name.substring(0, 1).toUpperCase(Locale.US), 16, true, textPrimary);
        initial.setGravity(Gravity.CENTER);
        box.addView(initial, new FrameLayout.LayoutParams(dp(40), dp(40)));
        if (iconUrl != null && iconUrl.startsWith("https://")) {
            ImageView image = new ImageView(this);
            image.setScaleType(ImageView.ScaleType.FIT_CENTER);
            box.addView(image, new FrameLayout.LayoutParams(dp(40), dp(40)));
            PosterLoader.load(image, iconUrl.replace("%size%", "128").replace("%exact_size%", "128"), dp(40), dp(10));
        }
        box.setLayoutParams(new LinearLayout.LayoutParams(dp(40), dp(40)));
        return box;
    }

    private View cloudStreamExtensionRow(CloudStreamExtension extension) {
        LinearLayout row = cloudStreamRow();
        row.setGravity(Gravity.TOP);
        row.addView(cloudStreamIcon(extension.getIconUrl(), extension.getName()));
        LinearLayout text = cloudStreamRowText(row);

        LinearLayout nameLine = new LinearLayout(this);
        nameLine.setOrientation(LinearLayout.HORIZONTAL);
        nameLine.setGravity(Gravity.CENTER_VERTICAL);
        TextView nameTv = label(extension.getName(), 14, true, textPrimary);
        nameTv.setSingleLine(true);
        nameTv.setEllipsize(TextUtils.TruncateAt.END);
        nameLine.addView(nameTv, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView verPill = label("v" + extension.getVersion(), 10, true, textSecondary);
        verPill.setPadding(dp(6), dp(1), dp(6), dp(1));
        verPill.setBackground(roundedBg(subtleInnerFill(), 999, dividerColor, 1));
        LinearLayout.LayoutParams vLp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
        );
        vLp.leftMargin = dp(6);
        nameLine.addView(verPill, vLp);
        text.addView(nameLine);

        boolean update = hasCloudStreamUpdate(extension);
        List<String> meta = new ArrayList<>();
        if (!extension.getLanguage().isEmpty()) meta.add(cloudStreamLanguageName(extension.getLanguage()));
        if (extension.getFileSize() > 0) meta.add(android.text.format.Formatter.formatShortFileSize(this, extension.getFileSize()));
        if (update) meta.add("Update available");
        if (!meta.isEmpty()) {
            TextView metaTv = label(TextUtils.join("  ·  ", meta), 10, true, update ? readableAccentColor() : textSecondary);
            metaTv.setPadding(0, dp(2), 0, 0);
            text.addView(metaTv);
        }
        if (!extension.getDescription().isEmpty()) {
            TextView description = label(extension.getDescription(), 11, false, textSecondary);
            description.setMaxLines(2);
            description.setEllipsize(TextUtils.TruncateAt.END);
            description.setPadding(0, dp(3), 0, 0);
            text.addView(description);
        }

        LinearLayout actions = new LinearLayout(this);
        actions.setOrientation(LinearLayout.VERTICAL);
        actions.setGravity(Gravity.END);
        if (extension.getInstalled()) {
            final boolean[] on = { extension.getEnabled() };
            final FrameLayout sw = buildSwitch(on[0]);
            sw.setOnClickListener(v -> {
                on[0] = !on[0];
                setSwitchChecked(sw, on[0]);
                app.tubestream.extension.cloudstream.CloudStreamBridge.setExtensionEnabled(extension.getInternalName(), on[0]);
                syncExtensionAddons();
                client.expireCached();
                reloadAddonsAndRender();
            });
            actions.addView(sw, switchParams());

            LinearLayout links = new LinearLayout(this);
            links.setOrientation(LinearLayout.HORIZONTAL);
            links.setGravity(Gravity.END);
            LinearLayout.LayoutParams lLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
            );
            lLp.topMargin = dp(6);

            if (extension.getEnabled() && cloudStreamWithSettings.contains(extension.getInternalName())) {
                Button settings = flatButton("Settings", readableAccentColor());
                settings.setTextSize(11f);
                settings.setPadding(dp(4), dp(2), dp(6), dp(2));
                settings.setOnClickListener(v -> {
                    if (cloudStreamBusy) return;
                    cloudStreamSettingsOpened = extension.getInternalName();
                    app.tubestream.extension.cloudstream.CloudStreamBridge.openExtensionSettings(this, cloudStreamSettingsOpened);
                });
                links.addView(settings, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(26)));
            }
            if (update) {
                Button upgrade = flatButton("Update", readableAccentColor());
                upgrade.setTextSize(11f);
                upgrade.setPadding(dp(4), dp(2), dp(6), dp(2));
                upgrade.setOnClickListener(v -> confirmCloudStreamDownload(Collections.singletonList(extension), true));
                links.addView(upgrade, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(26)));
            }
            Button delete = flatButton("Delete", statusRedText());
            delete.setTextSize(11f);
            delete.setPadding(dp(4), dp(2), dp(2), dp(2));
            delete.setOnClickListener(v -> new AlertDialog.Builder(this)
                .setTitle("Delete " + extension.getName() + "?")
                .setMessage("Restart the app afterwards to fully unload its code.")
                .setPositiveButton("Delete", (d, w) -> runCloudStreamTask("Deleting…", null, () -> {
                    app.tubestream.extension.cloudstream.CloudStreamBridge.uninstallExtension(extension.getInternalName());
                    return extension.getName() + " deleted.";
                }))
                .setNegativeButton("Cancel", null)
                .show());
            links.addView(delete, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(26)));
            actions.addView(links, lLp);
        } else {
            Button download = primaryRoundedButton("Download");
            download.setBackground(pressable(roundedBg(accentColor, 999, 0, 0)));
            download.setTextSize(12f);
            download.setEnabled(!cloudStreamBusy);
            download.setPadding(dp(14), 0, dp(14), 0);
            download.setOnClickListener(v -> confirmCloudStreamDownload(Collections.singletonList(extension), false));
            actions.addView(download, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(34)));
        }
        row.addView(actions);
        return row;
    }

    private void confirmCloudStreamDownload(List<CloudStreamExtension> targets, boolean update) {
        final List<CloudStreamExtension> list = new ArrayList<>(targets);
        final boolean one = list.size() == 1;
        final String what = one ? list.get(0).getName() : list.size() + " extensions";
        new AlertDialog.Builder(this)
            .setTitle((update ? "Update " : "Download ") + what + "?")
            .setMessage("This is third-party code that runs inside the app and can read its data. Only continue if you trust its repository.")
            .setPositiveButton(update ? "Update" : "Download", (d, w) -> runCloudStreamTask(
                (update ? "Updating " : "Downloading ") + what + "…", one ? what : "Extensions", () -> {
                    StringBuilder problems = new StringBuilder();
                    String last = "";
                    int ok = 0;
                    for (CloudStreamExtension e : list) {
                        last = app.tubestream.extension.cloudstream.CloudStreamBridge.installExtension(e.getInternalName());
                        if (last.startsWith("Installed ") && !last.contains("could not load")) ok++;
                        else problems.append('\n').append(e.getName()).append(": ").append(last);
                        // Updating must not switch a disabled extension back on
                        if (e.getInstalled() && !e.getEnabled()) {
                            app.tubestream.extension.cloudstream.CloudStreamBridge.setExtensionEnabled(e.getInternalName(), false);
                        }
                    }
                    String result = one ? last : "Finished " + ok + " of " + list.size() + "." + problems;
                    return update ? result + "\nRestart the app to load the new version." : result;
                }))
            .setNegativeButton("Cancel", null)
            .show();
    }

    private void showCloudstreamRefineMatchDialog(DetailsPageState st) {
        final CloudstreamBridge bridge = new CloudstreamBridge(this);
        final List<JSONObject> targets = new ArrayList<>();
        try {
            if (app.tubestream.extension.cloudstream.CloudStreamBridge.hasEnabledExtensions()) {
                JSONObject globalCs = new JSONObject();
                globalCs.put("pluginId", "cloudstream:runtime");
                globalCs.put("name", "All CloudStream (.cs3) providers");
                targets.add(globalCs);
            }
        } catch (Throwable ignored) {}
        if (targets.isEmpty()) {
            Toast.makeText(this, "Enable a CloudStream plugin or .cs3 extension in Settings → CloudStream first.", Toast.LENGTH_SHORT).show();
            return;
        }
        final CloudstreamIdMapStore mapStore = bridge.getIdMapStore();
        final String[] names = new String[targets.size()];
        for (int i = 0; i < targets.size(); i++) {
            JSONObject p = targets.get(i);
            String pId = p.optString("pluginId", "");
            JSONObject existing = mapStore.getMapping(st.metaId, pId);
            String tag = existing != null
                ? (existing.optBoolean("userOverride", false) ? " · pinned" : " · mapped")
                : "";
            names[i] = p.optString("name", "Plugin") + tag;
        }
        new AlertDialog.Builder(this)
            .setTitle("Refine match · " + st.title)
            .setItems(names, (d, which) -> showCloudstreamRefinePluginDialog(st, targets.get(which), mapStore))
            .setNegativeButton("Close", null)
            .show();
    }

    private void showCloudstreamRefinePluginDialog(DetailsPageState st, JSONObject plugin, CloudstreamIdMapStore mapStore) {
        final String pluginId = plugin.optString("pluginId", "");
        final String pluginName = plugin.optString("name", "Plugin");
        final JSONObject existing = mapStore.getMapping(st.metaId, pluginId);

        LinearLayout container = new LinearLayout(this);
        container.setOrientation(LinearLayout.VERTICAL);
        container.setPadding(dp(20), dp(10), dp(20), dp(4));

        String initialQuery = existing != null && !existing.optString("queryUsed", "").isEmpty()
            ? existing.optString("queryUsed", st.title)
            : st.title;
        String statusText = existing != null
            ? "Current: " + existing.optString("matchedTitle", "") + (existing.optBoolean("userOverride", false) ? " (pinned)" : " (auto)")
            : "No saved mapping yet · ID " + st.metaId;
        container.addView(label(statusText, 11, false, textSecondary));
        container.addView(spacer(8));

        final EditText queryInput = new EditText(this);
        queryInput.setSingleLine(true);
        queryInput.setHint("Alternate title for Cloudstream search");
        queryInput.setText(initialQuery);
        queryInput.setTextColor(textPrimary);
        queryInput.setHintTextColor(textSecondary);
        queryInput.setTextSize(13f);
        queryInput.setBackground(roundedBg(bgColor, 8, dividerColor, 1));
        queryInput.setPadding(dp(10), dp(8), dp(10), dp(8));
        container.addView(queryInput);

        container.addView(spacer(6));
        container.addView(label(
            "Saves a pinned title override used automatically when CloudStream searches for streams on this title.",
            10, false, textSecondary
        ));

        AlertDialog.Builder builder = new AlertDialog.Builder(this)
            .setTitle(pluginName)
            .setView(container)
            .setPositiveButton("Pin title", (d, w) -> {
                String q = queryInput.getText().toString().trim();
                if (q.isEmpty()) q = st.title;
                String norm = CloudstreamTitleMatcher.normalizeTitle(q);
                String ref = "manual:" + (norm.isEmpty() ? st.metaId : norm.replace(' ', '-'));
                mapStore.saveMapping(
                    st.metaId, pluginId, pluginName,
                    ref, q, st.year != null ? st.year : "",
                    st.type != null ? st.type : "movie",
                    100, true, q
                );
                Toast.makeText(this, "Pinned \"" + q + "\" for " + pluginName, Toast.LENGTH_SHORT).show();
            })
            .setNegativeButton("Cancel", null);
        if (existing != null) {
            builder.setNeutralButton("Reset", (d, w) -> {
                mapStore.removeMapping(st.metaId, pluginId);
                Toast.makeText(this, "Reset mapping for " + pluginName, Toast.LENGTH_SHORT).show();
            });
        }
        builder.show();
    }

    private TextView dataSectionLabel(String text, int topMarginDp) {
        TextView tv = label(text.toUpperCase(java.util.Locale.US), 11, true, textSecondary);
        tv.setLetterSpacing(0.06f);
        tv.setPadding(dp(4), dp(topMarginDp), dp(4), dp(8));
        tv.setIncludeFontPadding(false);
        return tv;
    }

    private FrameLayout buildDataIconBadge(String iconName, int fgColor, int bgColor, int strokeColor) {
        FrameLayout badge = new FrameLayout(this);
        badge.setBackground(roundedBg(bgColor, 13, strokeColor, 1));
        ImageView iv = new ImageView(this);
        iv.setImageDrawable(UiIcons.get(iconName, fgColor));
        badge.addView(iv, new FrameLayout.LayoutParams(dp(18), dp(18), Gravity.CENTER));
        return badge;
    }

    private LinearLayout buildDataCard(boolean withGlow) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(16), dp(16), dp(16), dp(16));
        Drawable bg;
        if (withGlow) {
            GradientDrawable gd = new GradientDrawable(
                GradientDrawable.Orientation.TR_BL,
                new int[] {
                    HostUiBridge.blendTowards(surfaceColor, accentColor, darkMode ? 0.22f : 0.10f),
                    surfaceColor
                }
            );
            gd.setCornerRadius(dp(22));
            gd.setStroke(dp(1), darkMode ? Color.argb(30, 255, 255, 255) : dividerColor);
            bg = gd;
        } else {
            bg = roundedBg(surfaceColor, 22, darkMode ? Color.argb(26, 255, 255, 255) : dividerColor, 1);
        }
        card.setBackground(bg);
        return card;
    }

    private View buildDataCleanupRow(
        String iconName,
        int badgeFg,
        int badgeBg,
        int badgeStroke,
        String title,
        int titleColor,
        String desc,
        TextView[] descOut,
        View trailingBadge,
        Runnable onClick
    ) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(10), dp(12), dp(10), dp(12));
        row.setBackground(pressable(roundedBg(Color.TRANSPARENT, 16, 0, 0)));
        row.setClickable(true);
        row.setFocusable(true);

        FrameLayout badge = buildDataIconBadge(iconName, badgeFg, badgeBg, badgeStroke);
        LinearLayout.LayoutParams bLp = new LinearLayout.LayoutParams(dp(38), dp(38));
        bLp.setMargins(0, 0, dp(11), 0);
        row.addView(badge, bLp);

        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);
        texts.setPadding(0, 0, dp(8), 0);
        TextView titleTv = label(title, 13, true, titleColor);
        titleTv.setLetterSpacing(-0.01f);
        titleTv.setIncludeFontPadding(false);
        texts.addView(titleTv);

        TextView descTv = label(desc, 11, false, textSecondary);
        descTv.setPadding(0, dp(2), 0, 0);
        descTv.setIncludeFontPadding(false);
        descTv.setFontFeatureSettings("tnum");
        texts.addView(descTv);
        if (descOut != null && descOut.length > 0) descOut[0] = descTv;
        row.addView(texts, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        if (trailingBadge != null) {
            LinearLayout.LayoutParams tLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
            );
            tLp.setMargins(0, 0, dp(6), 0);
            row.addView(trailingBadge, tLp);
        }

        ImageView chev = new ImageView(this);
        chev.setImageDrawable(UiIcons.get("chevron", textSecondary));
        chev.setAlpha(0.75f);
        row.addView(chev, new LinearLayout.LayoutParams(dp(16), dp(16)));

        row.setOnClickListener(v -> onClick.run());
        return row;
    }

    private void showDataConfirmSheet(
        String iconName,
        int badgeFg,
        int badgeBg,
        int badgeStroke,
        String title,
        String body,
        String confirmText,
        boolean danger,
        Runnable onConfirm
    ) {
        final android.app.Dialog dlg = new android.app.Dialog(this);
        dlg.requestWindowFeature(android.view.Window.FEATURE_NO_TITLE);

        FrameLayout root = new FrameLayout(this);
        root.setPadding(dp(14), 0, dp(14), dp(14));

        LinearLayout sheet = new LinearLayout(this);
        sheet.setOrientation(LinearLayout.VERTICAL);
        sheet.setPadding(dp(16), dp(12), dp(16), dp(16));
        GradientDrawable sheetBg = new GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            new int[] {
                HostUiBridge.blendTowards(surfaceColor, Color.WHITE, darkMode ? 0.06f : 0f),
                darkMode ? HostUiBridge.blendTowards(surfaceColor, Color.BLACK, 0.14f) : surfaceColor
            }
        );
        sheetBg.setCornerRadius(dp(26));
        sheetBg.setStroke(dp(1), darkMode ? Color.argb(46, 255, 255, 255) : dividerColor);
        sheet.setBackground(sheetBg);

        View handle = new View(this);
        handle.setBackground(roundedBg(darkMode ? Color.argb(56, 255, 255, 255) : dividerColor, 999, 0, 0));
        LinearLayout.LayoutParams hLp = new LinearLayout.LayoutParams(dp(36), dp(4));
        hLp.gravity = Gravity.CENTER_HORIZONTAL;
        hLp.bottomMargin = dp(14);
        sheet.addView(handle, hLp);

        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        FrameLayout iconBadge = buildDataIconBadge(iconName, badgeFg, badgeBg, badgeStroke);
        LinearLayout.LayoutParams iLp = new LinearLayout.LayoutParams(dp(38), dp(38));
        iLp.setMargins(0, 0, dp(11), 0);
        head.addView(iconBadge, iLp);
        TextView titleTv = label(title, 16, true, textPrimary);
        titleTv.setLetterSpacing(-0.01f);
        head.addView(titleTv, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        sheet.addView(head);

        sheet.addView(spacer(10));
        TextView bodyTv = label(body, 13, false, textSecondary);
        bodyTv.setLineSpacing(dp(3), 1f);
        sheet.addView(bodyTv);

        sheet.addView(spacer(16));
        LinearLayout actions = new LinearLayout(this);
        actions.setOrientation(LinearLayout.HORIZONTAL);

        Button cancelBtn = outlineButton("Cancel");
        cancelBtn.setTextSize(13f);
        cancelBtn.setTypeface(Typeface.DEFAULT_BOLD);
        cancelBtn.setBackground(pressable(roundedBg(
            darkMode ? Color.argb(18, 255, 255, 255) : surface2Color,
            999,
            darkMode ? Color.argb(46, 255, 255, 255) : dividerColor,
            1
        )));
        cancelBtn.setOnClickListener(v -> dlg.dismiss());
        LinearLayout.LayoutParams cLp = new LinearLayout.LayoutParams(0, dp(44), 1f);
        cLp.setMargins(0, 0, dp(9), 0);
        actions.addView(cancelBtn, cLp);

        Button confirmBtn = primaryRoundedButton(confirmText);
        confirmBtn.setTextSize(13f);
        int gradStart = danger ? Color.parseColor("#F87171") : HostUiBridge.blendTowards(accentColor, Color.WHITE, 0.14f);
        int gradEnd = danger ? Color.parseColor("#EF4444") : accentColor;
        GradientDrawable cGrad = new GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            new int[] { gradStart, gradEnd }
        );
        cGrad.setCornerRadius(dp(999));
        confirmBtn.setBackground(pressable(cGrad));
        confirmBtn.setTextColor(danger ? Color.WHITE : onAccentColor);
        confirmBtn.setOnClickListener(v -> {
            dlg.dismiss();
            onConfirm.run();
        });
        actions.addView(confirmBtn, new LinearLayout.LayoutParams(0, dp(44), 1f));
        sheet.addView(actions);

        root.addView(sheet, new FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM
        ));
        dlg.setContentView(root);
        android.view.Window win = dlg.getWindow();
        if (win != null) {
            win.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            win.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            win.setGravity(Gravity.BOTTOM);
            win.setDimAmount(0.62f);
        }
        dlg.setCanceledOnTouchOutside(true);
        dlg.show();
    }

    private String formatBytesNumber(long bytes) {
        if (bytes < 1024L) return String.valueOf(bytes);
        double kb = bytes / 1024.0;
        if (kb < 1024.0) return String.format(java.util.Locale.US, "%.0f", kb);
        return String.format(java.util.Locale.US, "%.1f", kb / 1024.0);
    }

    private String formatBytesUnit(long bytes) {
        if (bytes < 1024L) return "B";
        if (bytes < 1024L * 1024L) return "KB";
        return "MB";
    }

    private void renderDataPage() {
        final int cyanFg = Color.parseColor(darkMode ? "#38BDF8" : "#0284C7");
        final int cyanBg = Color.argb(darkMode ? 36 : 24, 56, 189, 248);
        final int cyanStroke = Color.argb(darkMode ? 72 : 64, 56, 189, 248);
        final int amberFg = Color.parseColor(darkMode ? "#FBBF24" : "#B45309");
        final int amberBg = Color.argb(darkMode ? 36 : 24, 251, 191, 36);
        final int amberStroke = Color.argb(darkMode ? 72 : 64, 251, 191, 36);
        final int dangerFg = Color.parseColor(darkMode ? "#F87171" : "#DC2626");
        final int dangerBg = Color.argb(darkMode ? 36 : 24, 248, 113, 113);
        final int dangerStroke = Color.argb(darkMode ? 76 : 64, 248, 113, 113);
        final int violetFg = darkMode ? HostUiBridge.blendTowards(accentColor, Color.WHITE, 0.35f) : accentColor;
        final int violetBg = withAlpha(accentColor, darkMode ? 46 : 26);
        final int violetStroke = withAlpha(accentColor, darkMode ? 90 : 72);

        // ==================== SECTION 1: CACHE USAGE ====================
        bodyContainer.addView(dataSectionLabel("Cache usage", 2));
        LinearLayout cacheCard = buildDataCard(true);

        LinearLayout cacheTop = new LinearLayout(this);
        cacheTop.setOrientation(LinearLayout.HORIZONTAL);
        cacheTop.setGravity(Gravity.TOP);

        LinearLayout totalCol = new LinearLayout(this);
        totalCol.setOrientation(LinearLayout.VERTICAL);
        TextView eyebrow = label("Total cached data", 11, true, textSecondary);
        eyebrow.setIncludeFontPadding(false);
        totalCol.addView(eyebrow);
        totalCol.addView(spacer(4));

        LinearLayout totalRow = new LinearLayout(this);
        totalRow.setOrientation(LinearLayout.HORIZONTAL);
        totalRow.setGravity(Gravity.BOTTOM);
        final TextView totalNumTv = label("--", 30, true, textPrimary);
        totalNumTv.setLetterSpacing(-0.04f);
        totalNumTv.setFontFeatureSettings("tnum");
        totalNumTv.setIncludeFontPadding(false);
        totalRow.addView(totalNumTv);
        final TextView totalUnitTv = label("MB", 14, true, textSecondary);
        totalUnitTv.setPadding(dp(5), 0, 0, dp(3));
        totalUnitTv.setIncludeFontPadding(false);
        totalRow.addView(totalUnitTv);
        totalCol.addView(totalRow);
        cacheTop.addView(totalCol, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        final TextView totalFilesPill = label("Calculating…", 11, true,
            darkMode ? HostUiBridge.blendTowards(accentColor, Color.WHITE, 0.55f) : accentColor);
        totalFilesPill.setFontFeatureSettings("tnum");
        totalFilesPill.setIncludeFontPadding(false);
        totalFilesPill.setPadding(dp(10), dp(5), dp(10), dp(5));
        totalFilesPill.setBackground(roundedBg(violetBg, 999, violetStroke, 1));
        cacheTop.addView(totalFilesPill);
        cacheCard.addView(cacheTop);

        // Segmented Storage Bar
        final LinearLayout storageBar = new LinearLayout(this);
        storageBar.setOrientation(LinearLayout.HORIZONTAL);
        storageBar.setPadding(dp(2), dp(2), dp(2), dp(2));
        storageBar.setBackground(roundedBg(
            darkMode ? Color.argb(132, 18, 18, 26) : withAlpha(textPrimary, 16),
            999,
            darkMode ? Color.argb(16, 255, 255, 255) : dividerColor,
            1
        ));
        final View barPosters = new View(this);
        GradientDrawable posterGrad = new GradientDrawable(
            GradientDrawable.Orientation.LEFT_RIGHT,
            new int[] { accentColor, HostUiBridge.blendTowards(accentColor, Color.WHITE, 0.18f) }
        );
        posterGrad.setCornerRadius(dp(999));
        barPosters.setBackground(posterGrad);

        final View barCatalog = new View(this);
        GradientDrawable catalogGrad = new GradientDrawable(
            GradientDrawable.Orientation.LEFT_RIGHT,
            new int[] { Color.parseColor("#0EA5E9"), Color.parseColor("#38BDF8") }
        );
        catalogGrad.setCornerRadius(dp(999));
        barCatalog.setBackground(catalogGrad);

        final View barGap = new View(this);
        storageBar.addView(barPosters, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 0f));
        storageBar.addView(barGap, new LinearLayout.LayoutParams(dp(2), ViewGroup.LayoutParams.MATCH_PARENT));
        storageBar.addView(barCatalog, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 0f));

        LinearLayout.LayoutParams barLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(10));
        barLp.topMargin = dp(14);
        barLp.bottomMargin = dp(12);
        cacheCard.addView(storageBar, barLp);

        // Breakdown rows
        final TextView postersFilesTv = label("—", 11, false, textSecondary);
        postersFilesTv.setFontFeatureSettings("tnum");
        final TextView postersSizeTv = label("—", 13, true, textPrimary);
        postersSizeTv.setFontFeatureSettings("tnum");

        final TextView catalogFilesTv = label("—", 11, false, textSecondary);
        catalogFilesTv.setFontFeatureSettings("tnum");
        final TextView catalogSizeTv = label("—", 13, true, textPrimary);
        catalogSizeTv.setFontFeatureSettings("tnum");

        int bdFill = darkMode ? Color.argb(108, 30, 30, 42) : withAlpha(textPrimary, 10);
        int bdStroke = darkMode ? Color.argb(16, 255, 255, 255) : dividerColor;

        LinearLayout pRow = new LinearLayout(this);
        pRow.setOrientation(LinearLayout.HORIZONTAL);
        pRow.setGravity(Gravity.CENTER_VERTICAL);
        pRow.setPadding(dp(11), dp(9), dp(11), dp(9));
        pRow.setBackground(roundedBg(bdFill, 13, bdStroke, 1));
        View pDot = new View(this);
        pDot.setBackground(roundedBg(HostUiBridge.blendTowards(accentColor, Color.WHITE, 0.16f), 999, 0, 0));
        LinearLayout.LayoutParams pDotLp = new LinearLayout.LayoutParams(dp(9), dp(9));
        pDotLp.setMargins(0, 0, dp(9), 0);
        pRow.addView(pDot, pDotLp);
        LinearLayout pText = new LinearLayout(this);
        pText.setOrientation(LinearLayout.VERTICAL);
        pText.addView(label("Posters cache", 13, true, textPrimary));
        pText.addView(postersFilesTv);
        pRow.addView(pText, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        pRow.addView(postersSizeTv);
        LinearLayout.LayoutParams pRowLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        pRowLp.bottomMargin = dp(8);
        cacheCard.addView(pRow, pRowLp);

        LinearLayout cRow = new LinearLayout(this);
        cRow.setOrientation(LinearLayout.HORIZONTAL);
        cRow.setGravity(Gravity.CENTER_VERTICAL);
        cRow.setPadding(dp(11), dp(9), dp(11), dp(9));
        cRow.setBackground(roundedBg(bdFill, 13, bdStroke, 1));
        View cDot = new View(this);
        cDot.setBackground(roundedBg(Color.parseColor("#38BDF8"), 999, 0, 0));
        LinearLayout.LayoutParams cDotLp = new LinearLayout.LayoutParams(dp(9), dp(9));
        cDotLp.setMargins(0, 0, dp(9), 0);
        cRow.addView(cDot, cDotLp);
        LinearLayout cText = new LinearLayout(this);
        cText.setOrientation(LinearLayout.VERTICAL);
        cText.addView(label("Catalog & metadata cache", 13, true, textPrimary));
        cText.addView(catalogFilesTv);
        cRow.addView(cText, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        cRow.addView(catalogSizeTv);
        LinearLayout.LayoutParams cRowLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        cRowLp.bottomMargin = dp(14);
        cacheCard.addView(cRow, cRowLp);

        // Clear image & catalog cache pill button
        final LinearLayout clearCachePill = new LinearLayout(this);
        clearCachePill.setOrientation(LinearLayout.HORIZONTAL);
        clearCachePill.setGravity(Gravity.CENTER);
        clearCachePill.setPadding(dp(14), dp(10), dp(14), dp(10));
        int secFill = darkMode ? Color.argb(16, 255, 255, 255) : surface2Color;
        int secStroke = darkMode ? Color.argb(46, 255, 255, 255) : dividerColor;
        clearCachePill.setBackground(pressable(roundedBg(secFill, 999, secStroke, 1)));
        ImageView trashIv = new ImageView(this);
        trashIv.setImageDrawable(UiIcons.get("trash", textPrimary));
        LinearLayout.LayoutParams trLp = new LinearLayout.LayoutParams(dp(15), dp(15));
        trLp.setMargins(0, 0, dp(8), 0);
        clearCachePill.addView(trashIv, trLp);
        TextView clearTv = label("Clear image & catalog cache", 13, true, textPrimary);
        clearTv.setIncludeFontPadding(false);
        clearCachePill.addView(clearTv);

        final Runnable applyCacheUi = () -> {
            long pf = cachedPosterFiles;
            long pb = cachedPosterBytes;
            long cf = cachedCatalogFiles;
            long cb = cachedCatalogBytes;
            long totalFiles = pf + cf;
            long totalBytes = pb + cb;

            if (!cachedStatsLoaded) {
                totalNumTv.setText("--");
                totalUnitTv.setText("MB");
                totalFilesPill.setText("Calculating…");
                postersFilesTv.setText("Calculating…");
                postersSizeTv.setText("—");
                catalogFilesTv.setText("Calculating…");
                catalogSizeTv.setText("—");
                clearCachePill.setEnabled(false);
                clearCachePill.setAlpha(0.48f);
                return;
            }
            totalNumTv.setText(formatBytesNumber(totalBytes));
            totalUnitTv.setText(formatBytesUnit(totalBytes));
            totalFilesPill.setText(totalFiles + (totalFiles == 1L ? " file" : " files"));
            postersFilesTv.setText(pf + (pf == 1L ? " file" : " files"));
            postersSizeTv.setText(formatBytes(pb));
            catalogFilesTv.setText(cf + (cf == 1L ? " file" : " files"));
            catalogSizeTv.setText(formatBytes(cb));

            LinearLayout.LayoutParams pLp = (LinearLayout.LayoutParams) barPosters.getLayoutParams();
            LinearLayout.LayoutParams cLp = (LinearLayout.LayoutParams) barCatalog.getLayoutParams();
            pLp.weight = totalBytes > 0L ? (float) pb : 0f;
            cLp.weight = totalBytes > 0L ? (float) cb : 0f;
            barPosters.setLayoutParams(pLp);
            barCatalog.setLayoutParams(cLp);
            barGap.setVisibility(pb > 0L && cb > 0L ? View.VISIBLE : View.GONE);

            boolean hasCache = totalBytes > 0L;
            clearCachePill.setEnabled(hasCache);
            clearCachePill.setClickable(hasCache);
            clearCachePill.setAlpha(hasCache ? 1f : 0.48f);
        };

        clearCachePill.setOnClickListener(v -> {
            long totalBytes = cachedPosterBytes + cachedCatalogBytes;
            long totalFiles = cachedPosterFiles + cachedCatalogFiles;
            if (totalBytes <= 0L) return;
            final String freedText = formatBytes(totalBytes);
            showDataConfirmSheet(
                "trash", violetFg, violetBg, violetStroke,
                "Clear image & catalog cache?",
                "Frees " + freedText + " across " + totalFiles + " cached files. Posters and catalog info will re-download automatically as you browse.",
                "Clear cache",
                false,
                () -> {
                    PosterLoader.clearCache(this);
                    StremioClient.clearCache(this);
                    cachedPosterFiles = 0L;
                    cachedPosterBytes = 0L;
                    cachedCatalogFiles = 0L;
                    cachedCatalogBytes = 0L;
                    cachedStatsLoaded = true;
                    cachedPosterStats = "0 files · 0 B";
                    cachedCatalogStats = "0 files · 0 B";
                    cachedStorageSummary = "0 B";
                    applyCacheUi.run();
                    Toast.makeText(this, "Cleared " + freedText + " (" + totalFiles + " files)", Toast.LENGTH_SHORT).show();
                }
            );
        });
        cacheCard.addView(clearCachePill, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(44)));
        bodyContainer.addView(cacheCard);

        applyCacheUi.run();
        refreshCacheStatsAsync(() -> {
            if ("settings".equals(activeTab) && "data".equals(settingsPage)) {
                applyCacheUi.run();
            }
        });

        // ==================== SECTION 2: BACKUP & RESTORE ====================
        bodyContainer.addView(dataSectionLabel("Backup & Restore", 18));
        LinearLayout backupCard = buildDataCard(false);

        LinearLayout backupHead = new LinearLayout(this);
        backupHead.setOrientation(LinearLayout.HORIZONTAL);
        backupHead.setGravity(Gravity.CENTER_VERTICAL);
        FrameLayout bIcon = buildDataIconBadge("download", violetFg, violetBg, violetStroke);
        LinearLayout.LayoutParams biLp = new LinearLayout.LayoutParams(dp(38), dp(38));
        biLp.setMargins(0, 0, dp(11), 0);
        backupHead.addView(bIcon, biLp);

        LinearLayout bMeta = new LinearLayout(this);
        bMeta.setOrientation(LinearLayout.VERTICAL);
        TextView bTitle = label("Portable JSON backup", 14, true, textPrimary);
        bTitle.setIncludeFontPadding(false);
        bMeta.addView(bTitle);
        TextView bSub = label("Uses Android's built-in file picker to save or restore everything below.", 11, false, textSecondary);
        bSub.setPadding(0, dp(2), 0, 0);
        bSub.setLineSpacing(dp(1), 1f);
        bMeta.addView(bSub);
        backupHead.addView(bMeta, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        backupCard.addView(backupHead);
        backupCard.addView(spacer(13));

        LinearLayout backupBtns = new LinearLayout(this);
        backupBtns.setOrientation(LinearLayout.HORIZONTAL);

        LinearLayout exportBtn = new LinearLayout(this);
        exportBtn.setOrientation(LinearLayout.HORIZONTAL);
        exportBtn.setGravity(Gravity.CENTER);
        exportBtn.setPadding(dp(12), dp(10), dp(12), dp(10));
        GradientDrawable expGrad = new GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            new int[] { HostUiBridge.blendTowards(accentColor, Color.WHITE, 0.14f), accentColor }
        );
        expGrad.setCornerRadius(dp(999));
        exportBtn.setBackground(pressable(expGrad));
        exportBtn.setClickable(true);
        exportBtn.setFocusable(true);
        ImageView expIv = new ImageView(this);
        expIv.setImageDrawable(UiIcons.get("upload", onAccentColor));
        LinearLayout.LayoutParams expIvLp = new LinearLayout.LayoutParams(dp(15), dp(15));
        expIvLp.setMargins(0, 0, dp(7), 0);
        exportBtn.addView(expIv, expIvLp);
        TextView expTv = label("Export backup", 12, true, onAccentColor);
        expTv.setSingleLine(true);
        expTv.setIncludeFontPadding(false);
        exportBtn.addView(expTv);
        exportBtn.setOnClickListener(v -> {
            String today = android.text.format.DateFormat.format("yyyy-MM-dd", System.currentTimeMillis()).toString();
            Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT);
            intent.addCategory(Intent.CATEGORY_OPENABLE);
            intent.setType("application/json");
            intent.putExtra(Intent.EXTRA_TITLE, "tubestream-backup-" + today + ".json");
            try { startActivityForResult(intent, REQ_EXPORT_BACKUP); }
            catch (Throwable t) { Toast.makeText(this, "No file picker available.", Toast.LENGTH_SHORT).show(); }
        });
        LinearLayout.LayoutParams expLp = new LinearLayout.LayoutParams(0, dp(45), 1f);
        expLp.setMargins(0, 0, dp(9), 0);
        backupBtns.addView(exportBtn, expLp);

        LinearLayout importBtn = new LinearLayout(this);
        importBtn.setOrientation(LinearLayout.HORIZONTAL);
        importBtn.setGravity(Gravity.CENTER);
        importBtn.setPadding(dp(12), dp(10), dp(12), dp(10));
        importBtn.setBackground(pressable(roundedBg(secFill, 999, secStroke, 1)));
        importBtn.setClickable(true);
        importBtn.setFocusable(true);
        ImageView impIv = new ImageView(this);
        impIv.setImageDrawable(UiIcons.get("download", textPrimary));
        LinearLayout.LayoutParams impIvLp = new LinearLayout.LayoutParams(dp(15), dp(15));
        impIvLp.setMargins(0, 0, dp(7), 0);
        importBtn.addView(impIv, impIvLp);
        TextView impTv = label("Import backup", 12, true, textPrimary);
        impTv.setSingleLine(true);
        impTv.setIncludeFontPadding(false);
        importBtn.addView(impTv);
        importBtn.setOnClickListener(v -> {
            Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            intent.addCategory(Intent.CATEGORY_OPENABLE);
            intent.setType("application/json");
            try { startActivityForResult(intent, REQ_IMPORT_BACKUP); }
            catch (Throwable t) { Toast.makeText(this, "No file picker available.", Toast.LENGTH_SHORT).show(); }
        });
        backupBtns.addView(importBtn, new LinearLayout.LayoutParams(0, dp(45), 1f));
        backupCard.addView(backupBtns);

        backupCard.addView(spacer(12));
        BadgeWrapLayout tagsRow = new BadgeWrapLayout(this, dp(6), dp(6));
        String[] backupTags = { "Addons", "Library", "Home rows", "Progress", "Settings & theme" };
        int tagFill = darkMode ? Color.argb(115, 30, 30, 42) : withAlpha(textPrimary, 10);
        int tagStroke = darkMode ? Color.argb(20, 255, 255, 255) : dividerColor;
        for (String tag : backupTags) {
            TextView pill = label(tag, 10, true, textSecondary);
            pill.setIncludeFontPadding(false);
            pill.setPadding(dp(8), dp(4), dp(8), dp(4));
            pill.setBackground(roundedBg(tagFill, 999, tagStroke, 1));
            tagsRow.addView(pill);
        }
        backupCard.addView(tagsRow);
        bodyContainer.addView(backupCard);

        // ==================== SECTION 3: CLEANUP ====================
        bodyContainer.addView(dataSectionLabel("Cleanup", 18));
        LinearLayout cleanCard = buildDataCard(false);
        cleanCard.setPadding(dp(6), dp(6), dp(6), dp(6));

        final int cwCount = libraryStore.getContinueWatching().size();
        final int watchedCount = libraryStore.getWatchedCount();
        final TextView[] cwDescRef = new TextView[1];
        final TextView[] watchedDescRef = new TextView[1];

        final TextView historyChip = label(String.valueOf(watchedCount), 11, true,
            watchedCount > 0 ? Color.parseColor(darkMode ? "#BAE6FD" : "#0369A1") : textSecondary);
        historyChip.setFontFeatureSettings("tnum");
        historyChip.setIncludeFontPadding(false);
        historyChip.setPadding(dp(8), dp(3), dp(8), dp(3));
        historyChip.setBackground(roundedBg(
            watchedCount > 0 ? cyanBg : (darkMode ? Color.argb(16, 255, 255, 255) : surface2Color),
            999,
            watchedCount > 0 ? cyanStroke : dividerColor,
            1
        ));

        cleanCard.addView(buildDataCleanupRow(
            "clock", amberFg, amberBg, amberStroke,
            "Clear continue watching", textPrimary,
            cwCount > 0 ? "Removes saved resume timestamps" : "No saved resume timestamps",
            cwDescRef, null,
            () -> showDataConfirmSheet(
                "clock", amberFg, amberBg, amberStroke,
                "Clear continue watching?",
                "Removes all saved resume timestamps. Your library and watched history won't be affected.",
                "Clear list",
                true,
                () -> {
                    libraryStore.clearContinueWatching();
                    if (cwDescRef[0] != null) cwDescRef[0].setText("No saved resume timestamps");
                    Toast.makeText(this, "Continue watching cleared.", Toast.LENGTH_SHORT).show();
                }
            )
        ));

        cleanCard.addView(insetDivider(12));

        cleanCard.addView(buildDataCleanupRow(
            "history", cyanFg, cyanBg, cyanStroke,
            "Clear watched history", textPrimary,
            "Watched items: " + watchedCount,
            watchedDescRef, historyChip,
            () -> showDataConfirmSheet(
                "history", cyanFg, cyanBg, cyanStroke,
                "Clear watched history?",
                "Removes " + watchedCount + " watched items from your history. Saved library items stay intact.",
                "Clear history",
                true,
                () -> {
                    libraryStore.clearWatched();
                    if (watchedDescRef[0] != null) watchedDescRef[0].setText("Watched items: 0");
                    historyChip.setText("0");
                    historyChip.setTextColor(textSecondary);
                    historyChip.setBackground(roundedBg(
                        darkMode ? Color.argb(16, 255, 255, 255) : surface2Color,
                        999, dividerColor, 1
                    ));
                    Toast.makeText(this, "Watched history cleared.", Toast.LENGTH_SHORT).show();
                    renderActiveTab();
                }
            )
        ));

        cleanCard.addView(insetDivider(12));

        cleanCard.addView(buildDataCleanupRow(
            "refresh", dangerFg, dangerBg, dangerStroke,
            "Reset settings to defaults",
            darkMode ? Color.parseColor("#FCA5A5") : dangerFg,
            "Keeps addons & saved library intact",
            null, null,
            () -> showDataConfirmSheet(
                "refresh", dangerFg, dangerBg, dangerStroke,
                "Reset settings to defaults?",
                "Restores theme, layout, and playback settings to default values. Your addons and saved library remain intact.",
                "Reset settings",
                true,
                () -> {
                    libraryStore.resetSettings();
                    Toast.makeText(this, "Settings reset.", Toast.LENGTH_SHORT).show();
                    recreate();
                }
            )
        ));

        LinearLayout.LayoutParams cleanLp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        );
        cleanLp.bottomMargin = dp(16);
        bodyContainer.addView(cleanCard, cleanLp);
    }

    // ==================== ACCOUNT & GOOGLE DRIVE BACKUP ====================
    private String formatSyncTime(long ms) {
        if (ms <= 0L) return "Never";
        try {
            return android.text.format.DateFormat.format("MMM d, HH:mm", ms).toString();
        } catch (Throwable ignored) {
            return "Saved";
        }
    }

    private void startDriveAction(String action) {
        pendingDriveAction = action;
        driveBackupInProgress = "backup".equals(action);
        if (!driveBackupInProgress) {
            Toast.makeText(this, "Connecting to Google Drive…", Toast.LENGTH_SHORT).show();
        }
        app.tubestream.extension.account.GoogleDriveBackupClient.requestDriveAuthorization(
            this, REQ_DRIVE_AUTH,
            new app.tubestream.extension.account.GoogleDriveBackupClient.AuthCallback() {
                @Override public void onAuthorized(String accessToken) {
                    runOnUiThread(() -> handleDriveAuthorized(accessToken));
                }
                @Override public void onResolutionLaunched() { }
                @Override public void onError(String message) {
                    runOnUiThread(() -> {
                        driveBackupInProgress = false;
                        if (!isFinishing() && !isDestroyed()) {
                            Toast.makeText(StremioActivity.this, message, Toast.LENGTH_LONG).show();
                            if ("settings".equals(activeTab) && "account".equals(settingsPage)) {
                                renderActiveTab();
                            }
                        }
                    });
                }
            }
        );
    }

    private void handleDriveAuthorized(String token) {
        String action = pendingDriveAction;
        safeExec(() -> {
            kotlin.Pair<String, String> userInfo =
                app.tubestream.extension.account.GoogleDriveBackupClient.fetchAccountEmailBestEffort(token);
            String email = userInfo.getFirst() != null ? userInfo.getFirst() : "";
            String name = userInfo.getSecond() != null ? userInfo.getSecond() : "";
            app.tubestream.extension.account.SecureTokenStore.setGoogleAccount(getApplicationContext(), email, name);

            if ("backup".equals(action)) {
                app.tubestream.extension.account.GoogleDriveBackupClient.OpResult res =
                    app.tubestream.extension.account.GoogleDriveBackupClient.performBackupNow(getApplicationContext(), token);
                main.post(() -> {
                    driveBackupInProgress = false;
                    if (isFinishing() || isDestroyed()) return;
                    Toast.makeText(this, res.getMessage(), Toast.LENGTH_LONG).show();
                    if ("settings".equals(activeTab)) renderActiveTab();
                });
                return;
            }
            driveBackupInProgress = false;

            if ("restore".equals(action)) {
                app.tubestream.extension.account.GoogleDriveBackupClient.OpResult inspected =
                    app.tubestream.extension.account.GoogleDriveBackupClient.inspectRemoteBackup(getApplicationContext(), token);
                main.post(() -> {
                    if (isFinishing() || isDestroyed()) return;
                    if (!inspected.getOk() || inspected.getFileId().isEmpty()) {
                        Toast.makeText(this, inspected.getMessage(), Toast.LENGTH_LONG).show();
                        return;
                    }
                    showDriveRestoreChoiceDialog(token, inspected.getFileId(), inspected.getRawJson());
                });
                return;
            }

            // "connect": check if an existing backup lives in Drive appDataFolder
            app.tubestream.extension.account.GoogleDriveBackupClient.OpResult inspected =
                app.tubestream.extension.account.GoogleDriveBackupClient.inspectRemoteBackup(getApplicationContext(), token);
            boolean hasLocal = libraryStore.hasMeaningfulData();
            main.post(() -> {
                if (isFinishing() || isDestroyed()) return;
                if (inspected.getOk() && !inspected.getFileId().isEmpty() && !inspected.getRawJson().isEmpty()) {
                    if (!hasLocal) {
                        new AlertDialog.Builder(this)
                            .setTitle("Backup found in Google Drive")
                            .setMessage("Restore your saved addons, library, watch progress, ratings, and settings now?")
                            .setPositiveButton("Restore", (d, w) -> applyDriveRestoreAsync(
                                token, inspected.getFileId(), inspected.getRawJson(),
                                app.tubestream.extension.account.BackupManager.RestoreMode.REPLACE))
                            .setNegativeButton("Later", (d, w) -> {
                                if ("settings".equals(activeTab)) renderActiveTab();
                            })
                            .show();
                    } else {
                        showDriveRestoreChoiceDialog(token, inspected.getFileId(), inspected.getRawJson());
                    }
                } else {
                    // Fresh account with no backup yet — create one automatically if local data exists.
                    if (hasLocal) {
                        safeExec(() -> {
                            app.tubestream.extension.account.GoogleDriveBackupClient.OpResult up =
                                app.tubestream.extension.account.GoogleDriveBackupClient.performBackupNow(getApplicationContext(), token);
                            main.post(() -> {
                                if (isFinishing() || isDestroyed()) return;
                                Toast.makeText(this, up.getOk() ? "Signed in and backed up to Google Drive." : up.getMessage(), Toast.LENGTH_LONG).show();
                                if ("settings".equals(activeTab)) renderActiveTab();
                            });
                        });
                    } else {
                        Toast.makeText(this, "Signed in to Google Drive backup.", Toast.LENGTH_SHORT).show();
                        if ("settings".equals(activeTab)) renderActiveTab();
                    }
                }
            });
        });
    }

    private void showDriveRestoreChoiceDialog(String token, String fileId, String rawJson) {
        app.tubestream.extension.account.BackupManager.SnapshotSummary sum =
            app.tubestream.extension.account.BackupManager.parseSummary(rawJson);
        String backupWhen = sum != null
            ? (formatSyncTime(sum.getExportedAtMs()) + (sum.getDeviceLabel().isEmpty() ? "" : " (" + sum.getDeviceLabel() + ")"))
            : "your Google Drive app folder";
        String countsLine = sum != null
            ? (sum.getSavedCount() + " saved · " + sum.getWatchedCount() + " watched · " + sum.getRatingsCount() + " rated")
            : "Contains your saved addons, library, watch progress, and settings.";

        final android.app.Dialog dlg = new android.app.Dialog(this);
        dlg.requestWindowFeature(android.view.Window.FEATURE_NO_TITLE);

        FrameLayout root = new FrameLayout(this);
        root.setPadding(dp(14), 0, dp(14), dp(14));

        LinearLayout sheet = new LinearLayout(this);
        sheet.setOrientation(LinearLayout.VERTICAL);
        sheet.setPadding(dp(16), dp(12), dp(16), dp(16));
        GradientDrawable sheetBg = new GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            new int[] {
                HostUiBridge.blendTowards(surfaceColor, Color.WHITE, darkMode ? 0.06f : 0f),
                darkMode ? HostUiBridge.blendTowards(surfaceColor, Color.BLACK, 0.14f) : surfaceColor
            }
        );
        sheetBg.setCornerRadius(dp(26));
        sheetBg.setStroke(dp(1), darkMode ? Color.argb(46, 255, 255, 255) : dividerColor);
        sheet.setBackground(sheetBg);

        View handle = new View(this);
        handle.setBackground(roundedBg(darkMode ? Color.argb(56, 255, 255, 255) : dividerColor, 999, 0, 0));
        LinearLayout.LayoutParams hLp = new LinearLayout.LayoutParams(dp(36), dp(4));
        hLp.gravity = Gravity.CENTER_HORIZONTAL;
        hLp.bottomMargin = dp(14);
        sheet.addView(handle, hLp);

        int badgeFg = darkMode ? HostUiBridge.blendTowards(accentColor, Color.WHITE, 0.35f) : accentColor;
        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        FrameLayout iconBadge = buildDataIconBadge(
            "download",
            badgeFg,
            withAlpha(accentColor, darkMode ? 46 : 26),
            withAlpha(accentColor, darkMode ? 88 : 70)
        );
        LinearLayout.LayoutParams iLp = new LinearLayout.LayoutParams(dp(38), dp(38));
        iLp.setMargins(0, 0, dp(11), 0);
        head.addView(iconBadge, iLp);
        TextView titleTv = label("Restore from Google Drive?", 16, true, textPrimary);
        titleTv.setLetterSpacing(-0.01f);
        head.addView(titleTv, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        sheet.addView(head);

        sheet.addView(spacer(10));
        TextView bodyTv = label(
            "Backup from " + backupWhen + ". " + countsLine
                + "\nChoose Replace to overwrite your local setup or Merge to keep your newest changes.",
            13, false, textSecondary
        );
        bodyTv.setLineSpacing(dp(3), 1f);
        bodyTv.setFontFeatureSettings("tnum");
        sheet.addView(bodyTv);

        sheet.addView(spacer(14));
        Button mergeBtn = outlineButton("Merge newest changes");
        mergeBtn.setTextSize(13f);
        mergeBtn.setTypeface(resolveTypeface(true, false));
        mergeBtn.setBackground(pressable(roundedBg(
            darkMode ? Color.argb(18, 255, 255, 255) : surface2Color,
            999,
            darkMode ? Color.argb(46, 255, 255, 255) : dividerColor,
            1
        )));
        mergeBtn.setOnClickListener(v -> {
            dlg.dismiss();
            applyDriveRestoreAsync(token, fileId, rawJson,
                app.tubestream.extension.account.BackupManager.RestoreMode.MERGE);
        });
        LinearLayout.LayoutParams mLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(44));
        mLp.bottomMargin = dp(8);
        sheet.addView(mergeBtn, mLp);

        LinearLayout actions = new LinearLayout(this);
        actions.setOrientation(LinearLayout.HORIZONTAL);

        Button cancelBtn = outlineButton("Cancel");
        cancelBtn.setTextSize(13f);
        cancelBtn.setTypeface(resolveTypeface(true, false));
        cancelBtn.setBackground(pressable(roundedBg(
            darkMode ? Color.argb(18, 255, 255, 255) : surface2Color,
            999,
            darkMode ? Color.argb(46, 255, 255, 255) : dividerColor,
            1
        )));
        cancelBtn.setOnClickListener(v -> {
            dlg.dismiss();
            if ("settings".equals(activeTab)) renderActiveTab();
        });
        LinearLayout.LayoutParams cLp = new LinearLayout.LayoutParams(0, dp(44), 1f);
        cLp.setMargins(0, 0, dp(9), 0);
        actions.addView(cancelBtn, cLp);

        Button replaceBtn = primaryRoundedButton("Replace local setup");
        replaceBtn.setTextSize(13f);
        GradientDrawable rGrad = new GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            new int[] { HostUiBridge.blendTowards(accentColor, Color.WHITE, 0.14f), accentColor }
        );
        rGrad.setCornerRadius(dp(999));
        replaceBtn.setBackground(pressable(rGrad));
        replaceBtn.setTextColor(onAccentColor);
        replaceBtn.setOnClickListener(v -> {
            dlg.dismiss();
            applyDriveRestoreAsync(token, fileId, rawJson,
                app.tubestream.extension.account.BackupManager.RestoreMode.REPLACE);
        });
        actions.addView(replaceBtn, new LinearLayout.LayoutParams(0, dp(44), 1f));
        sheet.addView(actions);

        root.addView(sheet, new FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM
        ));
        dlg.setContentView(root);
        android.view.Window win = dlg.getWindow();
        if (win != null) {
            win.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            win.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            win.setGravity(Gravity.BOTTOM);
            win.setDimAmount(0.62f);
        }
        dlg.setCanceledOnTouchOutside(true);
        dlg.show();
    }

    private void applyDriveRestoreAsync(
        String token, String fileId, String rawJson,
        app.tubestream.extension.account.BackupManager.RestoreMode mode
    ) {
        Toast.makeText(this, "Restoring backup…", Toast.LENGTH_SHORT).show();
        safeExec(() -> {
            app.tubestream.extension.account.GoogleDriveBackupClient.OpResult res =
                app.tubestream.extension.account.GoogleDriveBackupClient.performRestoreNow(
                    getApplicationContext(), mode, token, rawJson, fileId
                );
            main.post(() -> {
                if (isFinishing() || isDestroyed()) return;
                Toast.makeText(this, res.getMessage(), Toast.LENGTH_LONG).show();
                if (res.getOk()) {
                    reloadAddonsAndRender();
                    if (!res.getMissingExtensions().isEmpty()) {
                        showPostRestoreExtensionsDialog(res.getMissingExtensions());
                    }
                }
            });
        });
    }

    private void showPostRestoreExtensionsDialog(List<JSONObject> missing) {
        String[] labels = new String[missing.size()];
        boolean[] checked = new boolean[missing.size()];
        for (int i = 0; i < missing.size(); i++) {
            JSONObject d = missing.get(i);
            labels[i] = d.optString("name", d.optString("internalName")) + " (v" + d.optInt("version", 1) + ")";
            checked[i] = true;
        }
        new AlertDialog.Builder(this)
            .setTitle("Reinstall CloudStream extensions?")
            .setMultiChoiceItems(labels, checked, (dialog, which, isChecked) -> checked[which] = isChecked)
            .setPositiveButton("Install selected", (dialog, which) -> {
                List<String> ids = new ArrayList<>();
                for (int i = 0; i < missing.size(); i++) {
                    if (checked[i]) {
                        String id = missing.get(i).optString("internalName", "").trim();
                        if (!id.isEmpty()) ids.add(id);
                    }
                }
                if (ids.isEmpty()) return;
                Toast.makeText(this, "Installing " + ids.size() + " extension(s)…", Toast.LENGTH_SHORT).show();
                safeExec(() -> {
                    int ok = 0;
                    for (String id : ids) {
                        String msg = app.tubestream.extension.cloudstream.CloudStreamBridge.installExtension(id);
                        if (msg.startsWith("Installed ") && !msg.contains("could not load")) ok++;
                    }
                    final int installedOk = ok;
                    main.post(() -> {
                        if (isFinishing() || isDestroyed()) return;
                        Toast.makeText(this, "Reinstalled " + installedOk + "/" + ids.size() + " extension(s).", Toast.LENGTH_LONG).show();
                        reloadAddonsAndRender();
                    });
                });
            })
            .setNegativeButton("Skip", null)
            .show();
    }

    private String accountInitials(String name, String email) {
        String clean = name != null ? name.trim() : "";
        if (!clean.isEmpty()) {
            String[] parts = clean.split("\\s+");
            StringBuilder sb = new StringBuilder();
            for (String part : parts) {
                if (part == null || part.isEmpty()) continue;
                String letters = part.replaceAll("[^\\p{L}\\p{Nd}]", "");
                if (!letters.isEmpty()) {
                    sb.append(Character.toUpperCase(letters.charAt(0)));
                    if (sb.length() == 2) return sb.toString();
                }
            }
            if (sb.length() > 0) return sb.toString();
        }
        String cleanEmail = email != null ? email.trim() : "";
        if (!cleanEmail.isEmpty()) {
            return String.valueOf(Character.toUpperCase(cleanEmail.charAt(0)));
        }
        return "G";
    }

    private Drawable buildAccountHeroSurface(int borderColor) {
        GradientDrawable base = buildTrackingCardSurface(borderColor);
        GradientDrawable glow = new GradientDrawable();
        glow.setGradientType(GradientDrawable.RADIAL_GRADIENT);
        glow.setGradientCenter(0.88f, 0.05f);
        glow.setGradientRadius(dp(195));
        glow.setColors(new int[] {
            withAlpha(accentColor, darkMode ? 52 : 28),
            Color.TRANSPARENT
        });
        glow.setCornerRadius(dp(22));
        return new LayerDrawable(new Drawable[] { base, glow });
    }

    private void renderAccountPage() {
        boolean connected = app.tubestream.extension.account.SecureTokenStore.isGoogleConnected(this);
        String email = app.tubestream.extension.account.SecureTokenStore.getGoogleEmail(this);
        String name = app.tubestream.extension.account.SecureTokenStore.getGoogleDisplayName(this);
        long lastBackup = app.tubestream.extension.account.SecureTokenStore.getDriveLastBackupMs(this);
        String lastDevice = app.tubestream.extension.account.SecureTokenStore.getDriveLastDevice(this);
        String lastErr = app.tubestream.extension.account.SecureTokenStore.getDriveLastError(this);

        final int cardBorder = darkMode ? Color.argb(30, 255, 255, 255) : dividerColor;
        final int subFill = darkMode ? Color.argb(56, 18, 18, 28) : surface2Color;
        final int subStroke = darkMode ? Color.argb(22, 255, 255, 255) : dividerColor;
        final int okFg = Color.parseColor(darkMode ? "#6EE7B7" : "#047857");
        final int okBg = Color.argb(darkMode ? 36 : 26, 52, 211, 153);
        final int okStroke = Color.argb(darkMode ? 78 : 66, 52, 211, 153);
        final int errFg = Color.parseColor(darkMode ? "#FCA5A5" : "#B91C1C");
        final int errBg = Color.argb(darkMode ? 30 : 20, 248, 113, 113);
        final int errStroke = Color.argb(darkMode ? 74 : 64, 248, 113, 113);

        bodyContainer.addView(dataSectionLabel("Google Drive app folder", 2));

        LinearLayout heroCard = new LinearLayout(this);
        heroCard.setOrientation(LinearLayout.VERTICAL);
        heroCard.setPadding(dp(16), dp(16), dp(16), dp(16));
        heroCard.setBackground(buildAccountHeroSurface(cardBorder));
        LinearLayout.LayoutParams heroLp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        );
        heroLp.bottomMargin = dp(4);
        heroCard.setLayoutParams(heroLp);

        if (!connected) {
            heroCard.setGravity(Gravity.CENTER_HORIZONTAL);
            int badgeFg = darkMode ? HostUiBridge.blendTowards(accentColor, Color.WHITE, 0.35f) : accentColor;
            FrameLayout driveBadge = buildDataIconBadge(
                "cloud",
                badgeFg,
                withAlpha(accentColor, darkMode ? 46 : 26),
                withAlpha(accentColor, darkMode ? 88 : 70)
            );
            LinearLayout.LayoutParams dbLp = new LinearLayout.LayoutParams(dp(48), dp(48));
            dbLp.bottomMargin = dp(12);
            heroCard.addView(driveBadge, dbLp);

            TextView titleTv = label("Connect Google Drive", 15, true, textPrimary);
            titleTv.setGravity(Gravity.CENTER);
            titleTv.setIncludeFontPadding(false);
            heroCard.addView(titleTv);

            TextView intro = label(
                "Back up your addons, library, Home rows, watch progress, and theme privately to your hidden app folder.",
                12, false, textSecondary
            );
            intro.setGravity(Gravity.CENTER);
            intro.setPadding(dp(4), dp(6), dp(4), dp(15));
            intro.setLineSpacing(dp(2), 1f);
            heroCard.addView(intro);

            Button signInBtn = primaryRoundedButton("Sign in with Google");
            signInBtn.setTextSize(13f);
            GradientDrawable signGrad = new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                new int[] { HostUiBridge.blendTowards(accentColor, Color.WHITE, 0.16f), accentColor }
            );
            signGrad.setCornerRadius(dp(999));
            signInBtn.setBackground(pressable(signGrad));
            signInBtn.setOnClickListener(v -> startDriveAction("connect"));
            heroCard.addView(signInBtn, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(44)));
        } else {
            // Identity Header: Monogram Avatar + Name/Email + Synced/Error Pill
            LinearLayout headRow = new LinearLayout(this);
            headRow.setOrientation(LinearLayout.HORIZONTAL);
            headRow.setGravity(Gravity.CENTER_VERTICAL);

            FrameLayout avatarWrap = new FrameLayout(this);
            GradientDrawable avatarBg = new GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                new int[] {
                    HostUiBridge.blendTowards(accentColor, Color.WHITE, 0.18f),
                    HostUiBridge.blendTowards(accentColor, Color.BLACK, 0.24f)
                }
            );
            avatarBg.setCornerRadius(dp(15));
            avatarBg.setStroke(dp(1), Color.argb(darkMode ? 62 : 48, 255, 255, 255));
            FrameLayout avatarBox = new FrameLayout(this);
            avatarBox.setBackground(avatarBg);
            TextView initTv = label(accountInitials(name, email), 15, true, Color.WHITE);
            initTv.setGravity(Gravity.CENTER);
            initTv.setIncludeFontPadding(false);
            avatarBox.addView(initTv, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT, Gravity.CENTER
            ));
            avatarWrap.addView(avatarBox, new FrameLayout.LayoutParams(dp(46), dp(46)));

            View presenceDot = new View(this);
            presenceDot.setBackground(roundedBg(Color.parseColor("#34D399"), 999, surfaceColor, 2));
            FrameLayout.LayoutParams pLp = new FrameLayout.LayoutParams(dp(13), dp(13), Gravity.BOTTOM | Gravity.END);
            avatarWrap.addView(presenceDot, pLp);

            LinearLayout.LayoutParams avLp = new LinearLayout.LayoutParams(dp(48), dp(48));
            avLp.setMargins(0, 0, dp(11), 0);
            headRow.addView(avatarWrap, avLp);

            LinearLayout idCol = new LinearLayout(this);
            idCol.setOrientation(LinearLayout.VERTICAL);
            idCol.setPadding(0, 0, dp(8), 0);
            TextView nameTv = label(!name.isEmpty() ? name : "Google account connected", 15, true, textPrimary);
            nameTv.setLetterSpacing(-0.015f);
            nameTv.setIncludeFontPadding(false);
            nameTv.setSingleLine(true);
            nameTv.setEllipsize(TextUtils.TruncateAt.END);
            idCol.addView(nameTv);

            TextView emailTv = label(!email.isEmpty() ? email : "Drive app folder active", 11, false, textSecondary);
            emailTv.setPadding(0, dp(3), 0, 0);
            emailTv.setIncludeFontPadding(false);
            emailTv.setSingleLine(true);
            emailTv.setEllipsize(TextUtils.TruncateAt.END);
            idCol.addView(emailTv);
            headRow.addView(idCol, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            boolean hasErr = !lastErr.isEmpty();
            headRow.addView(buildTrackingStatusPill(
                hasErr ? "Issue" : "Synced",
                hasErr ? errFg : okFg,
                hasErr ? errBg : okBg,
                hasErr ? errStroke : okStroke
            ));
            LinearLayout.LayoutParams hrLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            );
            hrLp.bottomMargin = dp(13);
            heroCard.addView(headRow, hrLp);

            // 2-Cell Backup Metadata Grid (Last backup + Device)
            LinearLayout metaGrid = new LinearLayout(this);
            metaGrid.setOrientation(LinearLayout.HORIZONTAL);

            LinearLayout cell1 = new LinearLayout(this);
            cell1.setOrientation(LinearLayout.VERTICAL);
            cell1.setPadding(dp(11), dp(9), dp(11), dp(9));
            cell1.setBackground(roundedBg(subFill, 13, subStroke, 1));
            TextView lbl1 = label("Last backup", 10, true, textSecondary);
            lbl1.setIncludeFontPadding(false);
            cell1.addView(lbl1);
            TextView val1 = label(formatSyncTime(lastBackup), 12, true, textPrimary);
            val1.setPadding(0, dp(3), 0, 0);
            val1.setIncludeFontPadding(false);
            val1.setSingleLine(true);
            val1.setEllipsize(TextUtils.TruncateAt.END);
            val1.setFontFeatureSettings("tnum");
            cell1.addView(val1);
            LinearLayout.LayoutParams c1Lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            c1Lp.setMargins(0, 0, dp(8), 0);
            metaGrid.addView(cell1, c1Lp);

            String deviceText = !lastDevice.isEmpty() ? lastDevice : app.tubestream.extension.account.BackupManager.deviceLabel();
            LinearLayout cell2 = new LinearLayout(this);
            cell2.setOrientation(LinearLayout.VERTICAL);
            cell2.setPadding(dp(11), dp(9), dp(11), dp(9));
            cell2.setBackground(roundedBg(subFill, 13, subStroke, 1));
            TextView lbl2 = label("Device", 10, true, textSecondary);
            lbl2.setIncludeFontPadding(false);
            cell2.addView(lbl2);
            TextView val2 = label(deviceText, 12, true, textPrimary);
            val2.setPadding(0, dp(3), 0, 0);
            val2.setIncludeFontPadding(false);
            val2.setSingleLine(true);
            val2.setEllipsize(TextUtils.TruncateAt.END);
            cell2.addView(val2);
            metaGrid.addView(cell2, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            LinearLayout.LayoutParams mgLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            );
            mgLp.bottomMargin = dp(12);
            heroCard.addView(metaGrid, mgLp);

            // Inline Drive error banner if any
            if (hasErr) {
                LinearLayout errBox = new LinearLayout(this);
                errBox.setOrientation(LinearLayout.HORIZONTAL);
                errBox.setGravity(Gravity.CENTER_VERTICAL);
                errBox.setPadding(dp(10), dp(8), dp(10), dp(8));
                errBox.setBackground(roundedBg(errBg, 12, errStroke, 1));
                ImageView alertIv = new ImageView(this);
                alertIv.setImageDrawable(UiIcons.get("alert", errFg));
                LinearLayout.LayoutParams aLp = new LinearLayout.LayoutParams(dp(14), dp(14));
                aLp.setMargins(0, 0, dp(7), 0);
                errBox.addView(alertIv, aLp);
                TextView errTv = label(lastErr, 11, true, errFg);
                errTv.setMaxLines(2);
                errTv.setEllipsize(TextUtils.TruncateAt.END);
                errBox.addView(errTv, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
                LinearLayout.LayoutParams ebLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
                );
                ebLp.bottomMargin = dp(12);
                heroCard.addView(errBox, ebLp);
            }

            // Auto-backup changes Toggle Box
            final boolean[] autoEnabled = new boolean[] {
                app.tubestream.extension.account.SecureTokenStore.isDriveAutoBackupEnabled(this)
            };
            LinearLayout toggleBox = new LinearLayout(this);
            toggleBox.setOrientation(LinearLayout.HORIZONTAL);
            toggleBox.setGravity(Gravity.CENTER_VERTICAL);
            toggleBox.setPadding(dp(12), dp(10), dp(12), dp(10));
            toggleBox.setBackground(roundedBg(subFill, 15, subStroke, 1));
            LinearLayout.LayoutParams tbLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            );
            tbLp.bottomMargin = dp(13);

            LinearLayout tCol = new LinearLayout(this);
            tCol.setOrientation(LinearLayout.VERTICAL);
            tCol.setPadding(0, 0, dp(10), 0);
            TextView tTitle = label("Auto-backup changes", 13, true, textPrimary);
            tTitle.setIncludeFontPadding(false);
            tCol.addView(tTitle);
            TextView tSub = label("Syncs quietly in the background after edits", 11, false, textSecondary);
            tSub.setPadding(0, dp(2), 0, 0);
            tSub.setIncludeFontPadding(false);
            tCol.addView(tSub);
            toggleBox.addView(tCol, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            final FrameLayout autoSw = buildSwitch(autoEnabled[0]);
            toggleBox.addView(autoSw, new LinearLayout.LayoutParams(dp(materialMode ? 46 : 44), dp(materialMode ? 28 : 26)));
            toggleBox.setOnClickListener(v -> {
                boolean next = !autoEnabled[0];
                autoEnabled[0] = next;
                app.tubestream.extension.account.SecureTokenStore.setDriveAutoBackupEnabled(this, next);
                setSwitchChecked(autoSw, next);
                Toast.makeText(
                    this,
                    next ? "Auto-backup changes enabled" : "Auto-backup paused",
                    Toast.LENGTH_SHORT
                ).show();
            });
            heroCard.addView(toggleBox, tbLp);

            // Action Pair: Back up now + Restore now
            LinearLayout btnRow = new LinearLayout(this);
            btnRow.setOrientation(LinearLayout.HORIZONTAL);

            final LinearLayout backUpBtn = new LinearLayout(this);
            backUpBtn.setOrientation(LinearLayout.HORIZONTAL);
            backUpBtn.setGravity(Gravity.CENTER);
            backUpBtn.setClickable(!driveBackupInProgress);
            backUpBtn.setEnabled(!driveBackupInProgress);
            backUpBtn.setAlpha(driveBackupInProgress ? 0.7f : 1f);
            backUpBtn.setPadding(dp(12), dp(8), dp(12), dp(8));
            GradientDrawable bGrad = new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                new int[] { HostUiBridge.blendTowards(accentColor, Color.WHITE, 0.16f), accentColor }
            );
            bGrad.setCornerRadius(dp(999));
            backUpBtn.setBackground(pressable(bGrad));

            ImageView bIcon = new ImageView(this);
            bIcon.setImageDrawable(UiIcons.get("cloud", onAccentColor));
            LinearLayout.LayoutParams biLp = new LinearLayout.LayoutParams(dp(15), dp(15));
            biLp.setMargins(0, 0, dp(6), 0);
            backUpBtn.addView(bIcon, biLp);

            final TextView bLbl = label(driveBackupInProgress ? "Backing up…" : "Back up now", 12, true, onAccentColor);
            bLbl.setIncludeFontPadding(false);
            bLbl.setSingleLine(true);
            backUpBtn.addView(bLbl);
            backUpBtn.setOnClickListener(v -> {
                if (driveBackupInProgress) return;
                backUpBtn.setEnabled(false);
                backUpBtn.setAlpha(0.7f);
                bLbl.setText("Backing up…");
                startDriveAction("backup");
            });
            LinearLayout.LayoutParams buLp = new LinearLayout.LayoutParams(0, dp(44), 1f);
            buLp.setMargins(0, 0, dp(9), 0);
            btnRow.addView(backUpBtn, buLp);

            LinearLayout restoreBtn = new LinearLayout(this);
            restoreBtn.setOrientation(LinearLayout.HORIZONTAL);
            restoreBtn.setGravity(Gravity.CENTER);
            restoreBtn.setClickable(true);
            restoreBtn.setFocusable(true);
            restoreBtn.setPadding(dp(12), dp(8), dp(12), dp(8));
            restoreBtn.setBackground(pressable(roundedBg(
                darkMode ? Color.argb(18, 255, 255, 255) : surface2Color,
                999,
                darkMode ? Color.argb(46, 255, 255, 255) : dividerColor,
                1
            )));
            ImageView rIcon = new ImageView(this);
            rIcon.setImageDrawable(UiIcons.get("download", textPrimary));
            LinearLayout.LayoutParams riLp = new LinearLayout.LayoutParams(dp(15), dp(15));
            riLp.setMargins(0, 0, dp(6), 0);
            restoreBtn.addView(rIcon, riLp);
            TextView rLbl = label("Restore now", 12, true, textPrimary);
            rLbl.setIncludeFontPadding(false);
            rLbl.setSingleLine(true);
            restoreBtn.addView(rLbl);
            restoreBtn.setOnClickListener(v -> startDriveAction("restore"));
            btnRow.addView(restoreBtn, new LinearLayout.LayoutParams(0, dp(44), 1f));

            LinearLayout.LayoutParams brLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            );
            brLp.bottomMargin = dp(10);
            heroCard.addView(btnRow, brLp);

            // Soft Coral-Red Sign out Pill Button
            LinearLayout signOutBtn = new LinearLayout(this);
            signOutBtn.setOrientation(LinearLayout.HORIZONTAL);
            signOutBtn.setGravity(Gravity.CENTER);
            signOutBtn.setClickable(true);
            signOutBtn.setFocusable(true);
            signOutBtn.setBackground(pressable(roundedBg(errBg, 999, errStroke, 1)));
            ImageView soIcon = new ImageView(this);
            soIcon.setImageDrawable(UiIcons.get("logout", errFg));
            LinearLayout.LayoutParams soiLp = new LinearLayout.LayoutParams(dp(15), dp(15));
            soiLp.setMargins(0, 0, dp(6), 0);
            signOutBtn.addView(soIcon, soiLp);
            TextView soLbl = label("Sign out", 12, true, errFg);
            soLbl.setIncludeFontPadding(false);
            soLbl.setSingleLine(true);
            signOutBtn.addView(soLbl);
            signOutBtn.setOnClickListener(v -> showDataConfirmSheet(
                "logout", errFg, errBg, errStroke,
                "Sign out of Google?",
                "Pauses cloud backup on this device. Your existing Drive backup and local app setup stay safe.",
                "Sign out",
                true,
                () -> {
                    app.tubestream.extension.account.GoogleDriveBackupClient.signOut(this);
                    Toast.makeText(this, "Signed out of Google Drive.", Toast.LENGTH_SHORT).show();
                    renderActiveTab();
                }
            ));
            heroCard.addView(signOutBtn, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(42)
            ));
        }
        bodyContainer.addView(heroCard);

        // No Google account? Local JSON Backup Card
        bodyContainer.addView(dataSectionLabel("No Google account?", 16));
        LinearLayout jsonCard = new LinearLayout(this);
        jsonCard.setOrientation(LinearLayout.HORIZONTAL);
        jsonCard.setGravity(Gravity.CENTER_VERTICAL);
        jsonCard.setPadding(dp(14), dp(14), dp(14), dp(14));
        jsonCard.setBackground(pressable(buildTrackingCardSurface(cardBorder)));
        jsonCard.setClickable(true);
        jsonCard.setFocusable(true);

        int cyanFg = Color.parseColor(darkMode ? "#38BDF8" : "#0284C7");
        int cyanBg = Color.argb(darkMode ? 36 : 24, 56, 189, 248);
        int cyanStroke = Color.argb(darkMode ? 76 : 64, 56, 189, 248);
        FrameLayout jsonBadge = buildDataIconBadge("doc", cyanFg, cyanBg, cyanStroke);
        LinearLayout.LayoutParams jbLp = new LinearLayout.LayoutParams(dp(40), dp(40));
        jbLp.setMargins(0, 0, dp(12), 0);
        jsonCard.addView(jsonBadge, jbLp);

        LinearLayout jsonTexts = new LinearLayout(this);
        jsonTexts.setOrientation(LinearLayout.VERTICAL);
        jsonTexts.setPadding(0, 0, dp(8), 0);
        TextView jsonTitle = label("Use local JSON backup", 14, true, textPrimary);
        jsonTitle.setIncludeFontPadding(false);
        jsonTexts.addView(jsonTitle);
        TextView jsonSub = label("Export or import your full setup from device storage", 11, false, textSecondary);
        jsonSub.setPadding(0, dp(3), 0, 0);
        jsonSub.setLineSpacing(dp(1), 1f);
        jsonTexts.addView(jsonSub);
        jsonCard.addView(jsonTexts, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        ImageView jsonChev = new ImageView(this);
        jsonChev.setImageDrawable(UiIcons.get("chevron", textSecondary));
        jsonChev.setAlpha(0.75f);
        jsonCard.addView(jsonChev, new LinearLayout.LayoutParams(dp(17), dp(17)));
        jsonCard.setOnClickListener(v -> openSettingsPage("data"));
        bodyContainer.addView(jsonCard);

        // Privacy Scope Footnote
        LinearLayout noteRow = new LinearLayout(this);
        noteRow.setOrientation(LinearLayout.HORIZONTAL);
        noteRow.setGravity(Gravity.TOP);
        noteRow.setPadding(dp(4), dp(14), dp(4), dp(8));

        ImageView lockIv = new ImageView(this);
        lockIv.setImageDrawable(UiIcons.get("lock", textSecondary));
        LinearLayout.LayoutParams lLp = new LinearLayout.LayoutParams(dp(14), dp(14));
        lLp.setMargins(0, dp(2), dp(8), 0);
        noteRow.addView(lockIv, lLp);

        TextView scopeTv = label(
            "Stored privately inside your Drive app folder. Third-party tracking tokens remain encrypted on-device and are never uploaded.",
            11, false, textSecondary
        );
        scopeTv.setLineSpacing(dp(2), 1f);
        noteRow.addView(scopeTv, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        bodyContainer.addView(noteRow);
    }

    // ==================== TRAKT & SIMKL TRACKING ====================
    private String trackingFreqLongLabel(String freq) {
        if ("15m".equals(freq)) return "Every 15 min";
        if ("6h".equals(freq)) return "Every 6 hours";
        if ("daily".equals(freq)) return "Once daily";
        return "Every 1 hour";
    }

    private View buildTrackingStatusPill(String text, int fgColor, int bgColor, int strokeColor) {
        LinearLayout pill = new LinearLayout(this);
        pill.setOrientation(LinearLayout.HORIZONTAL);
        pill.setGravity(Gravity.CENTER_VERTICAL);
        pill.setPadding(dp(10), dp(4), dp(10), dp(4));
        pill.setBackground(roundedBg(bgColor, 999, strokeColor, 1));

        View dot = new View(this);
        dot.setBackground(roundedBg(fgColor, 999, 0, 0));
        LinearLayout.LayoutParams dLp = new LinearLayout.LayoutParams(dp(6), dp(6));
        dLp.setMargins(0, 0, dp(6), 0);
        pill.addView(dot, dLp);

        TextView tv = label(text, 10, true, fgColor);
        tv.setIncludeFontPadding(false);
        tv.setSingleLine(true);
        tv.setFontFeatureSettings("tnum");
        pill.addView(tv);
        return pill;
    }

    private GradientDrawable buildTrackingCardSurface(int borderColor) {
        GradientDrawable base = new GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            new int[] {
                darkMode ? HostUiBridge.blendTowards(surfaceColor, Color.WHITE, 0.05f) : surfaceColor,
                surfaceColor
            }
        );
        base.setCornerRadius(dp(22));
        base.setStroke(dp(1), borderColor);
        return base;
    }

    private Drawable buildTrackerServiceSurface(boolean isTrakt, int borderColor) {
        GradientDrawable base = buildTrackingCardSurface(borderColor);
        int tintRgb = isTrakt ? Color.rgb(237, 28, 36) : Color.rgb(34, 211, 238);
        GradientDrawable glow = new GradientDrawable();
        glow.setGradientType(GradientDrawable.RADIAL_GRADIENT);
        glow.setGradientCenter(0.92f, 0.05f);
        glow.setGradientRadius(dp(190));
        glow.setColors(new int[] {
            withAlpha(tintRgb, darkMode ? 36 : 24),
            Color.TRANSPARENT
        });
        glow.setCornerRadius(dp(22));
        return new LayerDrawable(new Drawable[] { base, glow });
    }

    private void renderTrackingPage() {
        app.tubestream.extension.tracking.TrackerStatus traktSt =
            app.tubestream.extension.tracking.TrackerSyncManager.getStatus(app.tubestream.extension.tracking.TrackerId.TRAKT);
        app.tubestream.extension.tracking.TrackerStatus simklSt =
            app.tubestream.extension.tracking.TrackerSyncManager.getStatus(app.tubestream.extension.tracking.TrackerId.SIMKL);

        int connectedCount = (traktSt.getConnected() ? 1 : 0) + (simklSt.getConnected() ? 1 : 0);
        boolean traktIssue = traktSt.getConnected() && (traktSt.getLastErrorCode() != 0 || !traktSt.getLastError().isEmpty());
        boolean simklIssue = simklSt.getConnected() && (simklSt.getLastErrorCode() != 0 || !simklSt.getLastError().isEmpty());
        int issueCount = (traktIssue ? 1 : 0) + (simklIssue ? 1 : 0);

        final int okFg = Color.parseColor(darkMode ? "#6EE7B7" : "#047857");
        final int okBg = Color.argb(darkMode ? 36 : 26, 52, 211, 153);
        final int okStroke = Color.argb(darkMode ? 78 : 66, 52, 211, 153);
        final int errFg = Color.parseColor(darkMode ? "#FCA5A5" : "#B91C1C");
        final int errBg = Color.argb(darkMode ? 36 : 24, 248, 113, 113);
        final int errStroke = Color.argb(darkMode ? 88 : 74, 248, 113, 113);

        // Summary Header Row
        LinearLayout summaryRow = new LinearLayout(this);
        summaryRow.setOrientation(LinearLayout.HORIZONTAL);
        summaryRow.setGravity(Gravity.CENTER_VERTICAL);
        summaryRow.setPadding(dp(2), dp(6), dp(2), dp(10));

        TextView headLbl = label("MEDIA TRACKING", 11, true, textSecondary);
        headLbl.setLetterSpacing(0.06f);
        headLbl.setIncludeFontPadding(false);
        summaryRow.addView(headLbl, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        LinearLayout pillsWrap = new LinearLayout(this);
        pillsWrap.setOrientation(LinearLayout.HORIZONTAL);
        pillsWrap.setGravity(Gravity.CENTER_VERTICAL);
        pillsWrap.addView(buildTrackingStatusPill(
            connectedCount + " connected",
            connectedCount > 0 ? okFg : textSecondary,
            connectedCount > 0 ? okBg : (darkMode ? Color.argb(18, 255, 255, 255) : surface2Color),
            connectedCount > 0 ? okStroke : dividerColor
        ));
        if (issueCount > 0) {
            View issuePill = buildTrackingStatusPill(issueCount + " issue", errFg, errBg, errStroke);
            LinearLayout.LayoutParams iLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
            );
            iLp.setMargins(dp(6), 0, 0, 0);
            pillsWrap.addView(issuePill, iLp);
        }
        summaryRow.addView(pillsWrap);
        bodyContainer.addView(summaryRow);

        // Auto sync Card
        bodyContainer.addView(buildAutoSyncCard());

        // Trakt & SIMKL Cards
        bodyContainer.addView(buildTrackerCard(
            app.tubestream.extension.tracking.TrackerId.TRAKT,
            traktSt,
            "Movies & TV standard · real-time scrobbling, history, watchlist & 1–10 ratings.",
            "Free accounts have stricter list/app caps (HTTP 420) and 7-day tokens."
        ));
        bodyContainer.addView(buildTrackerCard(
            app.tubestream.extension.tracking.TrackerId.SIMKL,
            simklSt,
            "Movies, TV & Anime · cross-IDs (IMDb, TMDB, MAL, AniList), 500 API req/day free tier, scrobbling & ratings.",
            null
        ));

        // Encrypted Sign-in Trust Footer Card
        bodyContainer.addView(buildTrackingTrustCard());
    }

    private View buildAutoSyncCard() {
        final int cardBorder = darkMode ? Color.argb(30, 255, 255, 255) : dividerColor;
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(14), dp(14), dp(14), dp(14));
        card.setBackground(buildTrackingCardSurface(cardBorder));
        LinearLayout.LayoutParams cardLp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        );
        cardLp.bottomMargin = dp(14);
        card.setLayoutParams(cardLp);

        final boolean[] enabledRef = new boolean[] { libraryStore.getTrackingAutoSync() };
        final String[] freqRef = new String[] { libraryStore.getTrackingAutoSyncFreq() };
        final boolean[] wifiRef = new boolean[] { libraryStore.getTrackingAutoSyncWifiOnly() };

        // Header row
        LinearLayout headerRow = new LinearLayout(this);
        headerRow.setOrientation(LinearLayout.HORIZONTAL);
        headerRow.setGravity(Gravity.CENTER_VERTICAL);

        int badgeFg = darkMode ? HostUiBridge.blendTowards(accentColor, Color.WHITE, 0.35f) : accentColor;
        FrameLayout badge = buildDataIconBadge(
            "sync",
            badgeFg,
            withAlpha(accentColor, darkMode ? 46 : 26),
            withAlpha(accentColor, darkMode ? 88 : 70)
        );
        LinearLayout.LayoutParams bLp = new LinearLayout.LayoutParams(dp(36), dp(36));
        bLp.setMargins(0, 0, dp(10), 0);
        headerRow.addView(badge, bLp);

        LinearLayout titleCol = new LinearLayout(this);
        titleCol.setOrientation(LinearLayout.VERTICAL);
        titleCol.setPadding(0, 0, dp(10), 0);
        TextView titleTv = label("Auto sync", 14, true, textPrimary);
        titleTv.setLetterSpacing(-0.01f);
        titleTv.setIncludeFontPadding(false);
        titleCol.addView(titleTv);

        final TextView summaryTv = label("", 11, false, textSecondary);
        summaryTv.setPadding(0, dp(3), 0, 0);
        summaryTv.setIncludeFontPadding(false);
        summaryTv.setSingleLine(true);
        summaryTv.setEllipsize(TextUtils.TruncateAt.END);
        summaryTv.setFontFeatureSettings("tnum");
        titleCol.addView(summaryTv);
        headerRow.addView(titleCol, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        final FrameLayout masterSw = buildSwitch(enabledRef[0]);
        headerRow.addView(masterSw, new LinearLayout.LayoutParams(dp(materialMode ? 46 : 44), dp(materialMode ? 28 : 26)));
        card.addView(headerRow);

        // Divider + Options Container
        View sep = divider();
        LinearLayout.LayoutParams sepLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 1);
        sepLp.topMargin = dp(12);
        sepLp.bottomMargin = dp(12);
        card.addView(sep, sepLp);

        final LinearLayout optionsBox = new LinearLayout(this);
        optionsBox.setOrientation(LinearLayout.VERTICAL);

        // Frequency segmented pills
        LinearLayout freqRow = new LinearLayout(this);
        freqRow.setOrientation(LinearLayout.HORIZONTAL);
        freqRow.setGravity(Gravity.CENTER_VERTICAL);

        TextView freqLbl = label("Frequency", 12, true, textSecondary);
        freqLbl.setIncludeFontPadding(false);
        freqRow.addView(freqLbl, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        LinearLayout pillGroup = new LinearLayout(this);
        pillGroup.setOrientation(LinearLayout.HORIZONTAL);
        pillGroup.setGravity(Gravity.CENTER_VERTICAL);
        pillGroup.setPadding(dp(3), dp(3), dp(3), dp(3));
        pillGroup.setBackground(roundedBg(
            darkMode ? Color.argb(62, 0, 0, 0) : surface2Color,
            999, cardBorder, 1
        ));

        final String[] freqIds = new String[] { "15m", "1h", "6h", "daily" };
        final String[] freqLabels = new String[] { "15m", "1h", "6h", "Daily" };
        final TextView[] freqCells = new TextView[freqIds.length];

        // Wi-Fi only nested toggle row
        LinearLayout wifiBox = new LinearLayout(this);
        wifiBox.setOrientation(LinearLayout.HORIZONTAL);
        wifiBox.setGravity(Gravity.CENTER_VERTICAL);
        wifiBox.setPadding(dp(11), dp(9), dp(11), dp(9));
        wifiBox.setBackground(roundedBg(
            darkMode ? Color.argb(46, 0, 0, 0) : surface2Color,
            13, cardBorder, 1
        ));
        LinearLayout.LayoutParams wLp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        );
        wLp.topMargin = dp(10);

        LinearLayout wifiTexts = new LinearLayout(this);
        wifiTexts.setOrientation(LinearLayout.VERTICAL);
        wifiTexts.setPadding(0, 0, dp(10), 0);
        TextView wifiTitle = label("Wi-Fi only", 12, true, textPrimary);
        wifiTitle.setIncludeFontPadding(false);
        wifiTexts.addView(wifiTitle);
        TextView wifiSub = label("Pause background sync on mobile data", 10, false, textSecondary);
        wifiSub.setPadding(0, dp(2), 0, 0);
        wifiSub.setIncludeFontPadding(false);
        wifiTexts.addView(wifiSub);
        wifiBox.addView(wifiTexts, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        final FrameLayout wifiSw = buildSwitch(wifiRef[0]);
        wifiBox.addView(wifiSw, new LinearLayout.LayoutParams(dp(materialMode ? 46 : 44), dp(materialMode ? 28 : 26)));

        final Runnable refreshAutoSyncUi = () -> {
            boolean on = enabledRef[0];
            summaryTv.setText(on
                ? (trackingFreqLongLabel(freqRef[0]) + " · " + (wifiRef[0] ? "Wi-Fi only" : "Any network"))
                : "Off · Manual sync only");
            setSwitchChecked(masterSw, on);
            setSwitchChecked(wifiSw, wifiRef[0]);
            optionsBox.setAlpha(on ? 1f : 0.45f);
            wifiBox.setEnabled(on);
            wifiBox.setClickable(on);
            for (int i = 0; i < freqIds.length; i++) {
                boolean active = freqIds[i].equals(freqRef[0]);
                TextView cell = freqCells[i];
                cell.setEnabled(on);
                cell.setClickable(on);
                cell.setTextColor(active ? onAccentColor : textSecondary);
                if (active) {
                    GradientDrawable g = new GradientDrawable(
                        GradientDrawable.Orientation.TOP_BOTTOM,
                        new int[] {
                            HostUiBridge.blendTowards(accentColor, Color.WHITE, 0.16f),
                            accentColor
                        }
                    );
                    g.setCornerRadius(dp(999));
                    cell.setBackground(pressable(g));
                } else {
                    cell.setBackground(pressable(roundedBg(Color.TRANSPARENT, 999, 0, 0)));
                }
            }
        };

        for (int i = 0; i < freqIds.length; i++) {
            final int idx = i;
            TextView cell = label(freqLabels[i], 11, true, textSecondary);
            cell.setGravity(Gravity.CENTER);
            cell.setIncludeFontPadding(false);
            cell.setSingleLine(true);
            cell.setMinHeight(dp(28));
            cell.setPadding(dp(10), dp(4), dp(10), dp(4));
            cell.setFontFeatureSettings("tnum");
            cell.setOnClickListener(v -> {
                if (!enabledRef[0] || freqIds[idx].equals(freqRef[0])) return;
                freqRef[0] = freqIds[idx];
                libraryStore.setTrackingAutoSyncFreq(freqIds[idx]);
                app.tubestream.extension.tracking.TrackerSyncManager.rescheduleAutoSync(this);
                refreshAutoSyncUi.run();
                Toast.makeText(this, "Auto sync set to " + trackingFreqLongLabel(freqIds[idx]), Toast.LENGTH_SHORT).show();
            });
            freqCells[i] = cell;
            LinearLayout.LayoutParams cLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(28)
            );
            if (i > 0) cLp.setMargins(dp(2), 0, 0, 0);
            pillGroup.addView(cell, cLp);
        }
        freqRow.addView(pillGroup);
        optionsBox.addView(freqRow);

        wifiBox.setOnClickListener(v -> {
            if (!enabledRef[0]) return;
            boolean next = !wifiRef[0];
            wifiRef[0] = next;
            libraryStore.setTrackingAutoSyncWifiOnly(next);
            app.tubestream.extension.tracking.TrackerSyncManager.rescheduleAutoSync(this);
            refreshAutoSyncUi.run();
            Toast.makeText(
                this,
                next ? "Auto sync restricted to Wi-Fi" : "Auto sync allowed on any network",
                Toast.LENGTH_SHORT
            ).show();
        });
        optionsBox.addView(wifiBox, wLp);
        card.addView(optionsBox);

        headerRow.setOnClickListener(v -> {
            boolean next = !enabledRef[0];
            enabledRef[0] = next;
            libraryStore.setTrackingAutoSync(next);
            app.tubestream.extension.tracking.TrackerSyncManager.rescheduleAutoSync(this);
            refreshAutoSyncUi.run();
            Toast.makeText(
                this,
                next ? ("Auto sync on (" + trackingFreqLongLabel(freqRef[0]) + ")") : "Auto sync turned off",
                Toast.LENGTH_SHORT
            ).show();
        });

        refreshAutoSyncUi.run();
        return card;
    }

    private View buildTrackerCard(
        app.tubestream.extension.tracking.TrackerId id,
        app.tubestream.extension.tracking.TrackerStatus st,
        String description,
        String capNote
    ) {
        final boolean isTrakt = id == app.tubestream.extension.tracking.TrackerId.TRAKT;
        final boolean hasError = st.getConnected() && (st.getLastErrorCode() != 0 || !st.getLastError().isEmpty());
        final int okFg = Color.parseColor(darkMode ? "#6EE7B7" : "#047857");
        final int okBg = Color.argb(darkMode ? 36 : 26, 52, 211, 153);
        final int okStroke = Color.argb(darkMode ? 78 : 66, 52, 211, 153);
        final int errFg = Color.parseColor(darkMode ? "#FCA5A5" : "#B91C1C");
        final int errBg = Color.argb(darkMode ? 36 : 24, 248, 113, 113);
        final int errStroke = Color.argb(darkMode ? 88 : 74, 248, 113, 113);
        final int cardBorder = hasError
            ? errStroke
            : (darkMode ? Color.argb(30, 255, 255, 255) : dividerColor);

        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(14), dp(14), dp(14), dp(14));
        card.setBackground(buildTrackerServiceSurface(isTrakt, cardBorder));
        LinearLayout.LayoutParams cardLp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        );
        cardLp.bottomMargin = dp(14);
        card.setLayoutParams(cardLp);

        // Header: Brand Monogram + Name/Handle/Sync + Status Pill
        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.TOP);

        int brandRgb = isTrakt ? Color.rgb(237, 28, 36) : Color.rgb(34, 211, 238);
        int markColor = isTrakt
            ? Color.parseColor(darkMode ? "#FF6B72" : "#DC2626")
            : Color.parseColor(darkMode ? "#67E8F9" : "#0E7490");
        GradientDrawable monogramBg = new GradientDrawable(
            GradientDrawable.Orientation.TL_BR,
            new int[] {
                withAlpha(brandRgb, darkMode ? 56 : 42),
                withAlpha(brandRgb, darkMode ? 20 : 14)
            }
        );
        monogramBg.setCornerRadius(dp(13));
        monogramBg.setStroke(dp(1), withAlpha(brandRgb, darkMode ? 96 : 74));

        FrameLayout monogram = new FrameLayout(this);
        monogram.setBackground(monogramBg);
        TextView markTv = label(isTrakt ? "T" : "S", 16, true, markColor);
        markTv.setIncludeFontPadding(false);
        markTv.setGravity(Gravity.CENTER);
        monogram.addView(markTv, new FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT, Gravity.CENTER
        ));
        LinearLayout.LayoutParams mLp = new LinearLayout.LayoutParams(dp(40), dp(40));
        mLp.setMargins(0, 0, dp(10), 0);
        header.addView(monogram, mLp);

        LinearLayout titleWrap = new LinearLayout(this);
        titleWrap.setOrientation(LinearLayout.VERTICAL);
        titleWrap.setPadding(0, 0, dp(8), 0);
        TextView nameTv = label(id.getDisplayName(), 15, true, textPrimary);
        nameTv.setLetterSpacing(-0.02f);
        nameTv.setIncludeFontPadding(false);
        titleWrap.addView(nameTv);

        String handleText = st.getConnected()
            ? (st.getUsername().isEmpty() ? "Connected" : "@" + st.getUsername())
            : "Sign in to enable sync";
        int handleColor = st.getConnected()
            ? (darkMode ? HostUiBridge.blendTowards(accentColor, Color.WHITE, 0.38f) : accentColor)
            : textSecondary;
        TextView handleTv = label(handleText, 11, true, handleColor);
        handleTv.setPadding(0, dp(2), 0, 0);
        handleTv.setIncludeFontPadding(false);
        handleTv.setSingleLine(true);
        handleTv.setEllipsize(TextUtils.TruncateAt.END);
        titleWrap.addView(handleTv);

        String syncLine = st.getConnected()
            ? ("Synced " + formatSyncTime(st.getLastSyncAtMs())
                + (st.getPendingQueueCount() > 0 ? " · " + st.getPendingQueueCount() + " queued" : ""))
            : (st.getConfigured() ? "Ready to connect · Not synced" : "App client ID not built in");
        TextView syncTv = label(syncLine, 10, false, textSecondary);
        syncTv.setPadding(0, dp(2), 0, 0);
        syncTv.setIncludeFontPadding(false);
        syncTv.setSingleLine(true);
        syncTv.setEllipsize(TextUtils.TruncateAt.END);
        syncTv.setFontFeatureSettings("tnum");
        titleWrap.addView(syncTv);

        header.addView(titleWrap, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        String badgeText = !st.getConnected()
            ? "Not connected"
            : (hasError ? (st.getLastErrorCode() > 0 ? ("HTTP " + st.getLastErrorCode()) : "Issue") : "Connected");
        View statusBadge = buildTrackingStatusPill(
            badgeText,
            !st.getConnected() ? textSecondary : (hasError ? errFg : okFg),
            !st.getConnected() ? (darkMode ? Color.argb(18, 255, 255, 255) : surface2Color) : (hasError ? errBg : okBg),
            !st.getConnected() ? dividerColor : (hasError ? errStroke : okStroke)
        );
        header.addView(statusBadge);
        card.addView(header);

        // Description
        TextView desc = label(description, 11, false, textSecondary);
        desc.setPadding(0, dp(10), 0, dp(capNote != null || hasError || st.getConnected() ? 10 : 12));
        desc.setLineSpacing(dp(2), 1f);
        card.addView(desc);

        // Subtle Amber Cap Note (Trakt)
        if (capNote != null && !capNote.isEmpty()) {
            int amberFg = Color.parseColor(darkMode ? "#FDE68A" : "#92400E");
            int amberBg = Color.argb(darkMode ? 32 : 22, 251, 191, 36);
            int amberStroke = Color.argb(darkMode ? 68 : 60, 251, 191, 36);
            LinearLayout noteBox = new LinearLayout(this);
            noteBox.setOrientation(LinearLayout.HORIZONTAL);
            noteBox.setGravity(Gravity.TOP);
            noteBox.setPadding(dp(10), dp(8), dp(10), dp(8));
            noteBox.setBackground(roundedBg(amberBg, 12, amberStroke, 1));
            LinearLayout.LayoutParams nLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            );
            nLp.bottomMargin = dp(10);

            ImageView infoIv = new ImageView(this);
            infoIv.setImageDrawable(UiIcons.get("info", amberFg));
            LinearLayout.LayoutParams iLp = new LinearLayout.LayoutParams(dp(14), dp(14));
            iLp.setMargins(0, dp(2), dp(8), 0);
            noteBox.addView(infoIv, iLp);

            TextView noteTv = label(capNote, 11, false, amberFg);
            noteTv.setLineSpacing(dp(1), 1f);
            noteBox.addView(noteTv, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            card.addView(noteBox, nLp);
        }

        // Inline Error Alert Banner + One-Tap Retry
        if (hasError) {
            LinearLayout errBox = new LinearLayout(this);
            errBox.setOrientation(LinearLayout.HORIZONTAL);
            errBox.setGravity(Gravity.CENTER_VERTICAL);
            errBox.setPadding(dp(10), dp(8), dp(10), dp(8));
            errBox.setBackground(roundedBg(errBg, 12, errStroke, 1));
            LinearLayout.LayoutParams eLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            );
            eLp.bottomMargin = dp(10);

            ImageView alertIv = new ImageView(this);
            alertIv.setImageDrawable(UiIcons.get("alert", errFg));
            LinearLayout.LayoutParams aLp = new LinearLayout.LayoutParams(dp(14), dp(14));
            aLp.setMargins(0, 0, dp(7), 0);
            errBox.addView(alertIv, aLp);

            String errMsg = !st.getLastError().isEmpty()
                ? st.getLastError()
                : (id.getDisplayName() + " returned HTTP " + st.getLastErrorCode() + ".");
            TextView errTv = label(errMsg, 11, true, errFg);
            errTv.setMaxLines(2);
            errTv.setEllipsize(TextUtils.TruncateAt.END);
            errBox.addView(errTv, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            final TextView retryBtn = label("Retry", 11, true, errFg);
            retryBtn.setIncludeFontPadding(false);
            retryBtn.setSingleLine(true);
            retryBtn.setPadding(dp(11), dp(5), dp(11), dp(5));
            retryBtn.setBackground(pressable(roundedBg(
                withAlpha(errFg, darkMode ? 32 : 24),
                999,
                withAlpha(errFg, 96),
                1
            )));
            LinearLayout.LayoutParams rLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
            );
            rLp.setMargins(dp(8), 0, 0, 0);
            retryBtn.setOnClickListener(v -> {
                retryBtn.setEnabled(false);
                retryBtn.setText("…");
                safeExec(() -> {
                    app.tubestream.extension.tracking.TrackerSyncResult res =
                        app.tubestream.extension.tracking.TrackerSyncManager.syncNow(id);
                    main.post(() -> {
                        if (isFinishing() || isDestroyed()) return;
                        Toast.makeText(this, res.getMessage(), Toast.LENGTH_LONG).show();
                        renderActiveTab();
                    });
                });
            });
            errBox.addView(retryBtn, rLp);
            card.addView(errBox, eLp);
        }

        if (st.getConnected()) {
            // Grouped Toggle Box
            LinearLayout toggleBox = new LinearLayout(this);
            toggleBox.setOrientation(LinearLayout.VERTICAL);
            toggleBox.setPadding(dp(12), dp(2), dp(12), dp(2));
            toggleBox.setBackground(roundedBg(
                darkMode ? Color.argb(46, 0, 0, 0) : surface2Color,
                16,
                darkMode ? Color.argb(28, 255, 255, 255) : dividerColor,
                1
            ));
            toggleBox.addView(toggleRow("Scrobbling", "Auto-send start, pause & stop progress", st.getScrobbleEnabled(),
                v -> app.tubestream.extension.tracking.TrackerSyncManager.setFeatureToggle(id, "scrobble", v)));
            toggleBox.addView(insetDivider(0));
            toggleBox.addView(toggleRow("Two-way history & watchlist", "Sync watched items and saved list", st.getSyncHistoryEnabled(),
                v -> app.tubestream.extension.tracking.TrackerSyncManager.setFeatureToggle(id, "history", v)));
            toggleBox.addView(insetDivider(0));
            toggleBox.addView(toggleRow("Sync 1–10 ratings", "Share ratings both ways", st.getSyncRatingsEnabled(),
                v -> app.tubestream.extension.tracking.TrackerSyncManager.setFeatureToggle(id, "ratings", v)));

            LinearLayout.LayoutParams tLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            );
            tLp.bottomMargin = dp(12);
            card.addView(toggleBox, tLp);

            // Sync now + Disconnect 2-Button Row
            LinearLayout btnRow = new LinearLayout(this);
            btnRow.setOrientation(LinearLayout.HORIZONTAL);

            final LinearLayout syncBtn = new LinearLayout(this);
            syncBtn.setOrientation(LinearLayout.HORIZONTAL);
            syncBtn.setGravity(Gravity.CENTER);
            syncBtn.setClickable(true);
            syncBtn.setFocusable(true);
            syncBtn.setPadding(dp(14), dp(8), dp(14), dp(8));
            GradientDrawable syncGrad = new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                new int[] {
                    HostUiBridge.blendTowards(accentColor, Color.WHITE, 0.16f),
                    accentColor
                }
            );
            syncGrad.setCornerRadius(dp(999));
            syncBtn.setBackground(pressable(syncGrad));

            ImageView syncIv = new ImageView(this);
            syncIv.setImageDrawable(UiIcons.get("refresh", onAccentColor));
            LinearLayout.LayoutParams siLp = new LinearLayout.LayoutParams(dp(14), dp(14));
            siLp.setMargins(0, 0, dp(6), 0);
            syncBtn.addView(syncIv, siLp);

            final TextView syncLabel = label("Sync now", 12, true, onAccentColor);
            syncLabel.setIncludeFontPadding(false);
            syncLabel.setSingleLine(true);
            syncBtn.addView(syncLabel);

            syncBtn.setOnClickListener(v -> {
                syncBtn.setEnabled(false);
                syncBtn.setAlpha(0.72f);
                syncLabel.setText("Syncing…");
                safeExec(() -> {
                    app.tubestream.extension.tracking.TrackerSyncResult res =
                        app.tubestream.extension.tracking.TrackerSyncManager.syncNow(id);
                    main.post(() -> {
                        if (isFinishing() || isDestroyed()) return;
                        Toast.makeText(this, res.getMessage(), Toast.LENGTH_LONG).show();
                        renderActiveTab();
                    });
                });
            });
            LinearLayout.LayoutParams sbLp = new LinearLayout.LayoutParams(0, dp(44), 1f);
            sbLp.setMargins(0, 0, dp(8), 0);
            btnRow.addView(syncBtn, sbLp);

            Button dcBtn = outlineButton("Disconnect");
            dcBtn.setTextSize(12.5f);
            dcBtn.setTypeface(resolveTypeface(true, false));
            dcBtn.setBackground(pressable(roundedBg(
                darkMode ? Color.argb(18, 255, 255, 255) : surface2Color,
                999,
                darkMode ? Color.argb(38, 255, 255, 255) : dividerColor,
                1
            )));
            dcBtn.setOnClickListener(v -> showDataConfirmSheet(
                "alert", errFg, errBg, errStroke,
                "Disconnect " + id.getDisplayName() + "?",
                "Removes your saved " + id.getDisplayName()
                    + " tokens from this device. Your local library, watched history, and ratings remain intact.",
                "Disconnect",
                true,
                () -> {
                    app.tubestream.extension.tracking.TrackerSyncManager.disconnect(id, true);
                    Toast.makeText(this, "Disconnected " + id.getDisplayName() + ".", Toast.LENGTH_SHORT).show();
                    renderActiveTab();
                }
            ));
            btnRow.addView(dcBtn, new LinearLayout.LayoutParams(0, dp(44), 1f));
            card.addView(btnRow);
        } else {
            // Disconnected: Primary Connect CTA + Quiet Secondary Row (Use code · Custom API client ID)
            Button connectBtn = primaryRoundedButton("Connect " + id.getDisplayName());
            connectBtn.setTextSize(13f);
            GradientDrawable connectGrad = new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                new int[] {
                    HostUiBridge.blendTowards(accentColor, Color.WHITE, 0.16f),
                    accentColor
                }
            );
            connectGrad.setCornerRadius(dp(999));
            connectBtn.setBackground(pressable(connectGrad));
            connectBtn.setOnClickListener(v -> {
                if (!st.getConfigured()) {
                    showTrackerCredentialsDialog(id, true);
                } else {
                    startBrowserTrackerAuth(id);
                }
            });
            card.addView(connectBtn, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(44)
            ));

            LinearLayout quietRow = new LinearLayout(this);
            quietRow.setOrientation(LinearLayout.HORIZONTAL);
            quietRow.setGravity(Gravity.CENTER);
            quietRow.setPadding(0, dp(10), 0, dp(2));

            TextView codeLink = label("Use code", 11, true, textSecondary);
            codeLink.setIncludeFontPadding(false);
            codeLink.setPadding(dp(10), dp(6), dp(10), dp(6));
            codeLink.setBackground(pressable(roundedBg(Color.TRANSPARENT, 999, 0, 0)));
            codeLink.setOnClickListener(v -> {
                if (!st.getConfigured()) {
                    showTrackerCredentialsDialog(id, false);
                } else {
                    startTrackerPairingDialog(id);
                }
            });
            quietRow.addView(codeLink);

            TextView sepDot = label("·", 11, false, withAlpha(textSecondary, 140));
            sepDot.setIncludeFontPadding(false);
            sepDot.setPadding(dp(2), 0, dp(2), 0);
            quietRow.addView(sepDot);

            TextView customKeyLink = label(
                st.getConfigured() ? "Use a different API client ID" : "Enter API client ID",
                11, false, textSecondary
            );
            customKeyLink.setIncludeFontPadding(false);
            customKeyLink.setPadding(dp(10), dp(6), dp(10), dp(6));
            customKeyLink.setBackground(pressable(roundedBg(Color.TRANSPARENT, 999, 0, 0)));
            customKeyLink.setOnClickListener(v -> showTrackerCredentialsDialog(id, false));
            quietRow.addView(customKeyLink);

            card.addView(quietRow);
        }

        return card;
    }

    private View buildTrackingTrustCard() {
        final int cardBorder = darkMode ? Color.argb(28, 255, 255, 255) : dividerColor;
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.HORIZONTAL);
        card.setGravity(Gravity.TOP);
        card.setPadding(dp(14), dp(14), dp(14), dp(14));
        card.setBackground(roundedBg(
            darkMode ? Color.argb(42, 0, 0, 0) : surface2Color,
            18, cardBorder, 1
        ));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        );
        lp.bottomMargin = dp(12);
        card.setLayoutParams(lp);

        int lockFg = Color.parseColor(darkMode ? "#34D399" : "#047857");
        int lockBg = Color.argb(darkMode ? 36 : 26, 52, 211, 153);
        int lockStroke = Color.argb(darkMode ? 78 : 66, 52, 211, 153);
        FrameLayout badge = buildDataIconBadge("lock", lockFg, lockBg, lockStroke);
        LinearLayout.LayoutParams bLp = new LinearLayout.LayoutParams(dp(34), dp(34));
        bLp.setMargins(0, 0, dp(10), 0);
        card.addView(badge, bLp);

        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);
        TextView titleTv = label("Encrypted on-device sign-in", 12, true, textPrimary);
        titleTv.setIncludeFontPadding(false);
        texts.addView(titleTv);

        TextView bodyTv = label(
            "Tap Connect to sign in directly in your browser and return automatically—no codes to type. Tokens stay encrypted on this device and are never uploaded to Google Drive.",
            11, false, textSecondary
        );
        bodyTv.setPadding(0, dp(4), 0, 0);
        bodyTv.setLineSpacing(dp(2), 1f);
        texts.addView(bodyTv);

        card.addView(texts, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        return card;
    }

    private void startBrowserTrackerAuth(app.tubestream.extension.tracking.TrackerId id) {
        String authUrl = app.tubestream.extension.tracking.TrackerSyncManager.buildBrowserAuthUrl(id);
        if (authUrl == null || authUrl.isEmpty()) {
            showTrackerCredentialsDialog(id, true);
            return;
        }
        try {
            Intent browserIntent = new Intent(Intent.ACTION_VIEW, Uri.parse(authUrl));
            browserIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(browserIntent);
            Toast.makeText(this, "Approve access on " + id.getDisplayName() + " to finish connecting.", Toast.LENGTH_LONG).show();
        } catch (Throwable t) {
            Toast.makeText(this, "No browser found. Using code pairing instead.", Toast.LENGTH_SHORT).show();
            startTrackerPairingDialog(id);
        }
    }

    private void handleOAuthRedirectIntent(Intent intent) {
        if (intent == null) return;
        Uri data = intent.getData();
        if (data == null) return;
        String scheme = data.getScheme();
        String host = data.getHost();
        if (!"tubestream".equalsIgnoreCase(scheme) || !"oauth".equalsIgnoreCase(host)) return;

        // Clear immediately so configuration changes never replay a single-use code.
        intent.setData(null);

        String path = data.getPath() != null ? data.getPath() : "";
        final app.tubestream.extension.tracking.TrackerId id;
        if (path.startsWith("/trakt")) {
            id = app.tubestream.extension.tracking.TrackerId.TRAKT;
        } else if (path.startsWith("/simkl")) {
            id = app.tubestream.extension.tracking.TrackerId.SIMKL;
        } else {
            return;
        }

        String error = data.getQueryParameter("error");
        if (error != null && !error.isEmpty()) {
            String desc = data.getQueryParameter("error_description");
            String msg = (desc != null && !desc.isEmpty()) ? desc : (id.getDisplayName() + " authorization was cancelled.");
            Toast.makeText(this, msg, Toast.LENGTH_LONG).show();
            return;
        }

        String code = data.getQueryParameter("code");
        String state = data.getQueryParameter("state");
        if (code == null || code.isEmpty()) {
            Toast.makeText(this, "Missing authorization code from " + id.getDisplayName() + ".", Toast.LENGTH_LONG).show();
            return;
        }

        Toast.makeText(this, "Connecting " + id.getDisplayName() + "…", Toast.LENGTH_SHORT).show();
        safeExec(() -> {
            app.tubestream.extension.tracking.PollOutcome out =
                app.tubestream.extension.tracking.TrackerSyncManager.completeBrowserAuth(id, code, state != null ? state : "");
            if (out.getState() == app.tubestream.extension.tracking.PollOutcome.State.AUTHORIZED) {
                app.tubestream.extension.tracking.TrackerSyncResult syncRes =
                    app.tubestream.extension.tracking.TrackerSyncManager.syncNow(id);
                main.post(() -> {
                    if (isFinishing() || isDestroyed()) return;
                    String msg = "Connected " + id.getDisplayName() + " as " + out.getUsername()
                        + (syncRes.getOk() ? " · Synced." : ".");
                    Toast.makeText(this, msg, Toast.LENGTH_LONG).show();
                    activeTab = "settings";
                    settingsPage = "tracking";
                    renderActiveTab();
                });
            } else {
                main.post(() -> {
                    if (isFinishing() || isDestroyed()) return;
                    Toast.makeText(this, out.getMessage(), Toast.LENGTH_LONG).show();
                    if ("settings".equals(activeTab)) renderActiveTab();
                });
            }
        });
    }

    private void showTrackerCredentialsDialog(app.tubestream.extension.tracking.TrackerId id, boolean startAfterSave) {
        LinearLayout form = new LinearLayout(this);
        form.setOrientation(LinearLayout.VERTICAL);
        form.setPadding(dp(20), dp(12), dp(20), dp(4));

        EditText clientIdInput = new EditText(this);
        clientIdInput.setHint(id.getDisplayName() + " Client ID");
        clientIdInput.setSingleLine(true);
        form.addView(clientIdInput);

        final EditText secretInput = (id == app.tubestream.extension.tracking.TrackerId.TRAKT) ? new EditText(this) : null;
        if (secretInput != null) {
            secretInput.setHint("Trakt Client Secret (optional)");
            secretInput.setSingleLine(true);
            form.addView(secretInput);
        }

        new AlertDialog.Builder(this)
            .setTitle(id.getDisplayName() + " API client ID")
            .setMessage("To enable one-tap sign-in without entering keys in the app, add " + id.name()
                + "_CLIENT_ID to your GitHub Secrets and register Redirect URI:\n" + id.getRedirectUri()
                + "\n\nOr enter a Client ID here for this device only:")
            .setView(form)
            .setPositiveButton("Save", (d, w) -> {
                String cid = clientIdInput.getText().toString().trim();
                String sec = secretInput != null ? secretInput.getText().toString().trim() : "";
                if (cid.isEmpty()) {
                    Toast.makeText(this, "Client ID cannot be empty.", Toast.LENGTH_SHORT).show();
                    return;
                }
                app.tubestream.extension.tracking.TrackerSyncManager.setCustomCredentials(id, cid, sec);
                renderActiveTab();
                if (startAfterSave) startBrowserTrackerAuth(id);
            })
            .setNegativeButton("Cancel", null)
            .show();
    }

    private void startTrackerPairingDialog(app.tubestream.extension.tracking.TrackerId id) {
        pairingDialogCancelled = false;
        Toast.makeText(this, "Requesting " + id.getDisplayName() + " pairing code…", Toast.LENGTH_SHORT).show();
        safeExec(() -> {
            app.tubestream.extension.tracking.DeviceCodeSession session =
                app.tubestream.extension.tracking.TrackerSyncManager.startPairing(id);
            main.post(() -> {
                if (isFinishing() || isDestroyed()) return;
                if (session == null) {
                    Toast.makeText(this, "Could not start " + id.getDisplayName() + " pairing. Check API key & network.", Toast.LENGTH_LONG).show();
                    return;
                }
                LinearLayout box = new LinearLayout(this);
                box.setOrientation(LinearLayout.VERTICAL);
                box.setGravity(Gravity.CENTER_HORIZONTAL);
                box.setPadding(dp(20), dp(16), dp(20), dp(8));

                TextView codeTv = new TextView(this);
                codeTv.setText(session.getUserCode());
                codeTv.setTextSize(28f);
                codeTv.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
                codeTv.setLetterSpacing(0.12f);
                codeTv.setTextColor(accentColor);
                codeTv.setPadding(0, dp(4), 0, dp(8));
                box.addView(codeTv);

                TextView hintTv = label("Open " + session.getVerificationUrl() + " and enter this code.", 12, false, textSecondary);
                hintTv.setGravity(Gravity.CENTER);
                box.addView(hintTv);

                final TextView timerTv = label("Waiting for approval…", 11, false, textSecondary);
                timerTv.setPadding(0, dp(8), 0, 0);
                box.addView(timerTv);

                AlertDialog dialog = new AlertDialog.Builder(this)
                    .setTitle("Pair " + id.getDisplayName())
                    .setView(box)
                    .setPositiveButton("Copy & Open", null)
                    .setNegativeButton("Cancel", (d, w) -> pairingDialogCancelled = true)
                    .setOnDismissListener(d -> pairingDialogCancelled = true)
                    .create();
                dialog.show();

                dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
                    android.content.ClipboardManager cm = (android.content.ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
                    if (cm != null) {
                        cm.setPrimaryClip(android.content.ClipData.newPlainText("Pairing code", session.getUserCode()));
                    }
                    Toast.makeText(this, "Code copied.", Toast.LENGTH_SHORT).show();
                    try {
                        startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(session.getVerificationUrl())));
                    } catch (Throwable ignored) {}
                });

                safeExec(() -> {
                    int intervalSec = Math.max(3, session.getIntervalSec());
                    while (!pairingDialogCancelled && System.currentTimeMillis() < session.getExpiresAtMs()) {
                        try { Thread.sleep(intervalSec * 1000L); } catch (InterruptedException ignored) { break; }
                        if (pairingDialogCancelled) break;
                        app.tubestream.extension.tracking.PollOutcome out =
                            app.tubestream.extension.tracking.TrackerSyncManager.pollPairing(session);
                        long leftSec = Math.max(0L, (session.getExpiresAtMs() - System.currentTimeMillis()) / 1000L);
                        if (out.getState() == app.tubestream.extension.tracking.PollOutcome.State.AUTHORIZED) {
                            main.post(() -> {
                                pairingDialogCancelled = true;
                                dialog.dismiss();
                                Toast.makeText(this, "Connected " + id.getDisplayName() + " as " + out.getUsername(), Toast.LENGTH_LONG).show();
                                if ("settings".equals(activeTab)) renderActiveTab();
                            });
                            return;
                        } else if (out.getState() == app.tubestream.extension.tracking.PollOutcome.State.SLOW_DOWN) {
                            intervalSec = Math.min(30, intervalSec + 5);
                        } else if (out.getState() == app.tubestream.extension.tracking.PollOutcome.State.EXPIRED
                                || out.getState() == app.tubestream.extension.tracking.PollOutcome.State.ERROR) {
                            main.post(() -> {
                                pairingDialogCancelled = true;
                                dialog.dismiss();
                                Toast.makeText(this, out.getMessage(), Toast.LENGTH_LONG).show();
                            });
                            return;
                        } else {
                            main.post(() -> {
                                if (!pairingDialogCancelled && dialog.isShowing()) {
                                    timerTv.setText("Waiting for approval… (" + leftSec + "s left)");
                                }
                            });
                        }
                    }
                });
            });
        });
    }

    // ==================== ADDON & NUVIO COLLECTIONS ====================
    private boolean isCollectionType(String type) {
        if (type == null) return false;
        String t = type.trim().toLowerCase(java.util.Locale.US);
        return "collection".equals(t) || "collections".equals(t) || "folder".equals(t) || "folders".equals(t);
    }

    private boolean isCollectionMeta(JSONObject m, String fallbackType) {
        if (m == null) return false;
        String t = m.optString("type", fallbackType);
        if (isCollectionType(t)) return true;
        if (m.optJSONArray("catalogSources") != null || m.optJSONArray("sources") != null
            || m.optJSONArray("catalogs") != null || m.optJSONArray("lists") != null
            || m.optJSONObject("catalogSource") != null) {
            return true;
        }
        JSONObject bh = m.optJSONObject("behaviorHints");
        if (bh != null) {
            if (bh.optBoolean("isCollection", false)) return true;
            String vm = bh.optString("viewMode", "");
            if ("collection".equalsIgnoreCase(vm) || "collections".equalsIgnoreCase(vm)) return true;
        }
        return false;
    }

    private List<LibraryStore.AddonCollectionGroup> getAllCollectionGroups() {
        List<LibraryStore.AddonCollectionGroup> out = new ArrayList<>();
        out.addAll(addonCollectionGroups);
        out.addAll(libraryStore.getImportedCollectionGroups());
        return out;
    }

    private boolean manifestDeclaresEmbeddedCollections(JSONObject manifest) {
        if (manifest == null) return false;
        if (manifest.has("collections") || manifest.has("folders")
            || manifest.has("nuvioCollections") || manifest.has("homeCollections")
            || manifest.has("collectionGroups")) {
            return true;
        }
        JSONObject bh = manifest.optJSONObject("behaviorHints");
        if (bh != null && (bh.has("collections") || bh.has("folders") || bh.has("nuvioCollections"))) {
            return true;
        }
        return false;
    }

    private String manifestCollectionsUrl(JSONObject manifest) {
        if (manifest == null) return "";
        String[] keys = {"collectionsUrl", "collections_url", "xperienceCollectionsUrl"};
        for (String k : keys) {
            String url = manifest.optString(k, "").trim();
            if (!url.isEmpty()) return url;
        }
        JSONObject bh = manifest.optJSONObject("behaviorHints");
        if (bh != null) {
            for (String k : keys) {
                String url = bh.optString(k, "").trim();
                if (!url.isEmpty()) return url;
            }
        }
        return "";
    }

    private void refreshAddonCollectionsAsync(int requestId) {
        final List<LoadedAddon> snap = new ArrayList<>(addons);
        safeExec(() -> {
            List<LibraryStore.AddonCollectionGroup> found = new ArrayList<>();
            for (LoadedAddon addon : snap) {
                if (!addonStore.isEnabled(addon.manifestUrl)) continue;
                int beforeCount = found.size();
                // 1. Embedded collections/folders inside manifest.json (including Nuvio/Xperience aliases)
                if (manifestDeclaresEmbeddedCollections(addon.manifest)) {
                    found.addAll(LibraryStore.parseNuvioCollectionsJson(
                        addon.manifest.toString(),
                        addon.name + " Collections",
                        addon.manifestUrl,
                        "addon"
                    ));
                }
                // 2. Fetch /collections.json, /nuvio/collections.json, or manifest.collectionsUrl
                //    (accepts both JSON objects and arrays; negative-cached for 30 min so zero 404 spam)
                if (found.size() == beforeCount) {
                    String explicitUrl = manifestCollectionsUrl(addon.manifest);
                    boolean declaresCollectionRes = StremioClient.supportsResource(addon.manifest, "collection")
                        || StremioClient.supportsResource(addon.manifest, "collections");
                    JSONArray cats = addon.manifest.optJSONArray("catalogs");
                    boolean hasCatalogs = cats != null && cats.length() > 0;
                    if (!explicitUrl.isEmpty() || declaresCollectionRes || hasCatalogs) {
                        StremioClient.Result<String> res = client.fetchCollectionsRaw(addon.manifestUrl, explicitUrl);
                        if (res != null && res.data != null) {
                            found.addAll(LibraryStore.parseNuvioCollectionsJson(
                                res.data,
                                addon.name + " Collections",
                                addon.manifestUrl,
                                "addon"
                            ));
                        }
                    }
                }
            }
            main.post(() -> {
                if (isFinishing() || isDestroyed() || requestId != reloadGeneration) return;
                boolean changed = found.size() != addonCollectionGroups.size();
                if (!changed) {
                    for (int i = 0; i < found.size(); i++) {
                        LibraryStore.AddonCollectionGroup a = found.get(i);
                        LibraryStore.AddonCollectionGroup b = addonCollectionGroups.get(i);
                        if (!a.id.equals(b.id) || !a.title.equals(b.title)
                            || a.folders.size() != b.folders.size()) {
                            changed = true;
                            break;
                        }
                        for (int j = 0; j < a.folders.size(); j++) {
                            String ca = a.folders.get(j).coverImageUrl != null ? a.folders.get(j).coverImageUrl : "";
                            String cb = b.folders.get(j).coverImageUrl != null ? b.folders.get(j).coverImageUrl : "";
                            if (!ca.equals(cb) || a.folders.get(j).hideTitle != b.folders.get(j).hideTitle) {
                                changed = true;
                                break;
                            }
                        }
                        if (changed) break;
                    }
                }
                addonCollectionGroups.clear();
                addonCollectionGroups.addAll(found);
                boolean rowsOnScreen = "home".equals(activeTab)
                    || ("settings".equals(activeTab) && "home".equals(settingsPage) && !draggingRow);
                if (changed && rowsOnScreen && activeAddonCollection == null && activeRowPage == null
                        && activeDetails == null) {
                    renderActiveTab();
                }
            });
        });
    }

    /** Xperience keeps collections outside the addon link, so say how to bring them in. */
    private void renderCollectionImportHint() {
        if (!getAllCollectionGroups().isEmpty() || libraryStore.isImportHintOff()) return;
        boolean xperience = false;
        for (LoadedAddon a : addons) {
            if (!addonStore.isEnabled(a.manifestUrl)) continue;
            String who = (a.name + " " + a.manifest.optString("id", "")).toLowerCase(java.util.Locale.US);
            if (who.contains("xperience")) { xperience = true; break; }
        }
        if (!xperience) return;
        LinearLayout card = settingsCard();
        card.addView(label("Show your collections", 14, true, textPrimary));
        TextView msg = label("The Xperience addon link does not include collections. In Xperience, "
            + "finish step 4 and download collections.json, then import it here.", 12, false, textSecondary);
        msg.setPadding(0, dp(4), 0, dp(10));
        card.addView(msg);
        Button importBtn = primaryRoundedButton("Import collections.json");
        importBtn.setOnClickListener(v -> showImportCollectionsDialog());
        card.addView(importBtn, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(38)));
        bodyContainer.addView(card);
    }

    private void renderAddonCollectionFolderRow(LinearLayout parent, List<LibraryStore.AddonCollectionFolder> folders) {
        HorizontalScrollView hsv = new HorizontalScrollView(this);
        hsv.setHorizontalScrollBarEnabled(false);
        hsv.setNestedScrollingEnabled(false);
        hsv.setOverScrollMode(View.OVER_SCROLL_NEVER);
        hsv.setOnScrollChangeListener((v, sx, sy, ox, oy) -> PosterLoader.scheduleVisibilityCheck());

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        for (LibraryStore.AddonCollectionFolder f : folders) {
            row.addView(buildAddonCollectionCard(f));
        }
        hsv.addView(row);
        parent.addView(hsv);
    }

    private View buildAddonCollectionCard(LibraryStore.AddonCollectionFolder f) {
        String shape = f.tileShape != null ? f.tileShape : "LANDSCAPE";
        int wDp;
        int hDp;
        if ("POSTER".equals(shape)) {
            wDp = 112; hDp = 166;
        } else if ("SQUARE".equals(shape)) {
            wDp = 122; hDp = 122;
        } else {
            wDp = 196; hDp = 110;
        }
        int cardW = dp(wDp);
        int cardH = dp(hDp);
        boolean hasCover = f.coverImageUrl != null && !f.coverImageUrl.isEmpty();
        boolean cleanLogoTile = f.hideTitle && hasCover;

        LinearLayout wrap = new LinearLayout(this);
        wrap.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(cardW, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(0, 0, dp(10), dp(4));
        wrap.setLayoutParams(lp);

        FrameLayout frame = new FrameLayout(this);
        frame.setBackground(roundedBg(surfaceColor, 12, 0, 0));
        frame.setClipToOutline(true); // the cover takes the tile's rounded corners
        if (hasCover) {
            ImageView img = new ImageView(this);
            img.setScaleType(ImageView.ScaleType.CENTER_CROP);
            frame.addView(img, new FrameLayout.LayoutParams(cardW, cardH));
            PosterLoader.load(img, f.coverImageUrl, Math.min(cardW + dp(48), 460));
            addAnimatedCover(frame, f, cardW, cardH);
        } else if (f.coverEmoji != null && !f.coverEmoji.isEmpty()) {
            TextView emoji = label(f.coverEmoji, 34, false, textPrimary);
            emoji.setGravity(Gravity.CENTER);
            frame.addView(emoji, new FrameLayout.LayoutParams(cardW, cardH));
        }

        // Only draw scrim + title overlay when hideTitle is false or cover art is missing
        if (!cleanLogoTile) {
            View scrim = new View(this);
            scrim.setBackground(new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{Color.TRANSPARENT, Color.argb(190, 0, 0, 0)}
            ));
            frame.addView(scrim, new FrameLayout.LayoutParams(cardW, cardH));

            TextView tOverlay = label(f.title, 13, true, Color.WHITE);
            tOverlay.setMaxLines(2);
            tOverlay.setEllipsize(TextUtils.TruncateAt.END);
            tOverlay.setPadding(dp(10), 0, dp(10), dp(8));
            frame.addView(tOverlay, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM
            ));

            // Small catalog count pill only on titled cards (never covers clean brand logos)
            int count = f.sources != null ? f.sources.size() : 0;
            if (count > 0) {
                TextView badge = label(count + (count == 1 ? " list" : " lists"), 9, true, Color.WHITE);
                badge.setIncludeFontPadding(false);
                badge.setPadding(dp(6), dp(3), dp(6), dp(3));
                badge.setBackground(roundedBg(Color.argb(190, 15, 15, 18), 6, 0, 0));
                FrameLayout.LayoutParams blp = new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP | Gravity.END
                );
                blp.setMargins(0, dp(6), dp(6), 0);
                frame.addView(badge, blp);
            }
        }

        wrap.addView(frame, new LinearLayout.LayoutParams(cardW, cardH));
        if (!f.hideTitle) {
            TextView cap = label(f.title, 11, true, textPrimary);
            cap.setSingleLine(true);
            cap.setEllipsize(TextUtils.TruncateAt.END);
            cap.setPadding(dp(2), dp(4), dp(2), 0);
            wrap.addView(cap);
        }

        wrap.setOnClickListener(v -> {
            activeAddonCollection = f;
            renderActiveTab();
        });
        return wrap;
    }

    /** Lays the folder's GIF (or a GIF cover) over the still image. */
    private void addAnimatedCover(FrameLayout frame, LibraryStore.AddonCollectionFolder f, int w, int h) {
        String url = f.focusGifEnabled && f.focusGifUrl != null && !f.focusGifUrl.isEmpty()
            ? f.focusGifUrl : null;
        if (url == null && f.coverImageUrl != null
            && f.coverImageUrl.toLowerCase(java.util.Locale.US).contains(".gif")) url = f.coverImageUrl;
        if (url == null) return;
        ImageView anim = new ImageView(this);
        anim.setScaleType(ImageView.ScaleType.CENTER_CROP);
        frame.addView(anim, new FrameLayout.LayoutParams(w, h));
        PosterLoader.loadAnimated(anim, url, Math.min(w, 640));
    }

    private void loadCollectionCatalogShelf(LinearLayout slot, CatalogRef colRef) {
        slot.removeAllViews();
        slot.addView(homeSectionHeader(colRef.label));
        safeCatalogExec(() -> {
            StremioClient.Result<JSONObject> res = client.fetchCatalog(colRef.addon.manifestUrl, colRef.type, colRef.id, null, null);
            JSONArray metas = (res != null && res.data != null) ? res.data.optJSONArray("metas") : null;
            if (metas == null || metas.length() == 0) {
                main.post(() -> slot.setVisibility(View.GONE));
                return;
            }
            List<LibraryStore.AddonCollectionFolder> folders = new ArrayList<>();
            for (int i = 0; i < metas.length(); i++) {
                JSONObject m = metas.optJSONObject(i);
                if (m == null) continue;
                LibraryStore.AddonCollectionFolder f = LibraryStore.parseCollectionFolder(m, colRef.addon.manifestUrl);
                if (f != null) {
                    folders.add(f);
                } else {
                    // Fallback: meta-based collection cover whose nested catalogs come from /meta/
                    LibraryStore.AddonCollectionFolder mf = new LibraryStore.AddonCollectionFolder();
                    mf.id = m.optString("id", colRef.id + "_" + i);
                    mf.title = m.optString("name", m.optString("title", "Collection"));
                    mf.coverImageUrl = m.optString("poster", m.optString("background", ""));
                    mf.tileShape = "LANDSCAPE".equalsIgnoreCase(m.optString("posterShape", "")) ? "LANDSCAPE" : "POSTER";
                    mf.addonManifestUrl = colRef.addon.manifestUrl;
                    mf.description = m.optString("description", "");
                    LibraryStore.CatalogSourceRef metaStub = new LibraryStore.CatalogSourceRef();
                    metaStub.addonUrl = colRef.addon.manifestUrl;
                    metaStub.catalogId = "__meta__:" + colRef.type + ":" + mf.id;
                    metaStub.type = colRef.type;
                    metaStub.label = mf.title;
                    mf.sources.add(metaStub);
                    folders.add(mf);
                }
            }
            main.post(() -> {
                if (isFinishing() || isDestroyed() || !slot.isAttachedToWindow()) return;
                if (folders.isEmpty()) slot.setVisibility(View.GONE);
                else renderAddonCollectionFolderRow(slot, folders);
            });
        });
    }

    private static String normalizeIdToken(String s) {
        if (s == null) return "";
        return s.toLowerCase(java.util.Locale.US).replaceAll("[^a-z0-9]", "");
    }

    private String resolveAddonUrlForSource(LibraryStore.CatalogSourceRef src, String fallbackAddonUrl) {
        if (src.addonUrl != null && !src.addonUrl.isEmpty()) return src.addonUrl;
        if (src.addonId != null && !src.addonId.isEmpty()) {
            String target = src.addonId.toLowerCase(java.util.Locale.US);
            String targetNorm = normalizeIdToken(src.addonId);
            for (LoadedAddon a : addons) {
                if (!addonStore.isEnabled(a.manifestUrl)) continue;
                String aid = a.manifest.optString("id", "").toLowerCase(java.util.Locale.US);
                String aidNorm = normalizeIdToken(aid);
                String aname = a.name != null ? a.name.toLowerCase(java.util.Locale.US) : "";
                String anameNorm = normalizeIdToken(aname);
                if (aid.equals(target) || aid.contains(target) || (!aid.isEmpty() && target.contains(aid))
                    || aname.contains(target)
                    || (!targetNorm.isEmpty() && (aidNorm.equals(targetNorm)
                        || aidNorm.contains(targetNorm)
                        || (!aidNorm.isEmpty() && targetNorm.contains(aidNorm))
                        || anameNorm.contains(targetNorm)))) {
                    return a.manifestUrl;
                }
            }
        }
        // Smart match: find any enabled addon whose manifest declares this exact catalogId
        if (src.catalogId != null && !src.catalogId.isEmpty() && !src.catalogId.startsWith("__meta__:")) {
            String fallbackMatch = "";
            boolean anyType = src.type == null || src.type.isEmpty() || "all".equalsIgnoreCase(src.type);
            for (LoadedAddon a : addons) {
                if (!addonStore.isEnabled(a.manifestUrl)) continue;
                JSONArray cats = a.manifest.optJSONArray("catalogs");
                if (cats == null) continue;
                for (int i = 0; i < cats.length(); i++) {
                    JSONObject c = cats.optJSONObject(i);
                    if (c == null) continue;
                    if (src.catalogId.equals(c.optString("id", ""))) {
                        if (anyType || src.type.equalsIgnoreCase(c.optString("type", ""))) {
                            return a.manifestUrl;
                        }
                        if (fallbackMatch.isEmpty()) fallbackMatch = a.manifestUrl;
                    }
                }
            }
            if (!fallbackMatch.isEmpty()) return fallbackMatch;
        }
        if (fallbackAddonUrl != null && !fallbackAddonUrl.isEmpty()) return fallbackAddonUrl;
        for (LoadedAddon a : addons) {
            if (addonStore.isEnabled(a.manifestUrl)) return a.manifestUrl;
        }
        return "";
    }

    private List<LibraryStore.CatalogSourceRef> expandSourceRef(LibraryStore.CatalogSourceRef src, String addonUrl) {
        List<LibraryStore.CatalogSourceRef> out = new ArrayList<>();
        boolean anyType = src.type == null || src.type.isEmpty() || "all".equalsIgnoreCase(src.type);
        if (!anyType || src.catalogId == null || src.catalogId.startsWith("__meta__:")) {
            out.add(src);
            return out;
        }
        for (LoadedAddon a : addons) {
            if (!a.manifestUrl.equals(addonUrl)) continue;
            JSONArray cats = a.manifest.optJSONArray("catalogs");
            if (cats == null) break;
            for (int i = 0; i < cats.length(); i++) {
                JSONObject c = cats.optJSONObject(i);
                if (c == null || !src.catalogId.equals(c.optString("id", ""))) continue;
                String t = c.optString("type", "").trim();
                if (t.isEmpty()) continue;
                LibraryStore.CatalogSourceRef expanded = new LibraryStore.CatalogSourceRef();
                expanded.addonId = src.addonId;
                expanded.addonUrl = addonUrl;
                expanded.catalogId = src.catalogId;
                expanded.type = t;
                expanded.label = c.optString("name", src.label);
                expanded.genre = src.genre;
                out.add(expanded);
            }
            break;
        }
        if (out.isEmpty()) {
            LibraryStore.CatalogSourceRef m = new LibraryStore.CatalogSourceRef();
            m.addonId = src.addonId; m.addonUrl = addonUrl; m.catalogId = src.catalogId;
            m.type = "movie"; m.label = src.label; m.genre = src.genre;
            LibraryStore.CatalogSourceRef s = new LibraryStore.CatalogSourceRef();
            s.addonId = src.addonId; s.addonUrl = addonUrl; s.catalogId = src.catalogId;
            s.type = "series"; s.label = src.label; s.genre = src.genre;
            out.add(m);
            out.add(s);
        }
        return out;
    }

    private void renderAddonCollectionView(LibraryStore.AddonCollectionFolder col) {
        int heroW = getResources().getDisplayMetrics().widthPixels;
        int heroH = Math.round(heroW * 9f / 16f);
        FrameLayout hero = new FrameLayout(this);
        hero.setBackgroundColor(surfaceColor);
        // The cover fills the whole header. The backdrop is only used when there is no cover,
        // or behind a square or poster cover so that nothing gets cut off.
        boolean hasCover = col.coverImageUrl != null && !col.coverImageUrl.isEmpty();
        boolean hasBackdrop = col.heroBackdropUrl != null && !col.heroBackdropUrl.isEmpty();
        boolean wide = "LANDSCAPE".equals(col.tileShape);
        String base = hasCover && (wide || !hasBackdrop) ? col.coverImageUrl
            : hasBackdrop ? col.heroBackdropUrl : null;
        if (base != null) {
            ImageView iv = new ImageView(this);
            iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
            iv.setContentDescription(col.title);
            hero.addView(iv, new FrameLayout.LayoutParams(heroW, heroH));
            PosterLoader.load(iv, base, Math.min(heroW, 1080), 0);
            if (wide && base.equals(col.coverImageUrl)) addAnimatedCover(hero, col, heroW, heroH);
        }
        if (hasCover && !wide) {
            View scrim = new View(this);
            scrim.setBackgroundColor(Color.argb(150, 0, 0, 0));
            hero.addView(scrim, new FrameLayout.LayoutParams(heroW, heroH));
            int coverW = "SQUARE".equals(col.tileShape) ? heroH : heroH * 2 / 3;
            FrameLayout front = new FrameLayout(this);
            ImageView frontIv = new ImageView(this);
            frontIv.setScaleType(ImageView.ScaleType.FIT_CENTER);
            front.addView(frontIv, new FrameLayout.LayoutParams(coverW, heroH));
            PosterLoader.load(frontIv, col.coverImageUrl, Math.min(coverW, 720), 0);
            addAnimatedCover(front, col, coverW, heroH);
            hero.addView(front, new FrameLayout.LayoutParams(coverW, heroH, Gravity.CENTER_HORIZONTAL));
        }
        // Fade only the lower edge into the page so the cover stays clear
        View fade = new View(this);
        fade.setBackground(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
            new int[]{Color.TRANSPARENT, bgColor}));
        FrameLayout.LayoutParams fadeLp = new FrameLayout.LayoutParams(heroW, heroH / 4, Gravity.BOTTOM);
        hero.addView(fade, fadeLp);

        View back = HostUiBridge.createOverlayButton(
            this, HostUiBridge.ICON_BACK, "←", "Back", false, Color.WHITE, v -> onBackPressed()
        );
        back.setBackground(roundedBg(Color.argb(120, 0, 0, 0), 20, 0, 0));
        FrameLayout.LayoutParams backLp = new FrameLayout.LayoutParams(dp(40), dp(40), Gravity.TOP | Gravity.START);
        backLp.setMargins(dp(12), dp(12), 0, 0);
        hero.addView(back, backLp);
        bodyContainer.addView(hero, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, heroH));

        final LinearLayout listSlot = new LinearLayout(this);
        listSlot.setOrientation(LinearLayout.VERTICAL);
        listSlot.setPadding(dp(12), 0, dp(12), 0);
        // The name always sits above the tabs, even when the Home tile hides it
        listSlot.addView(label(col.title, 22, true, textPrimary));
        if (col.description != null && !col.description.isEmpty()) {
            listSlot.addView(label(col.description, 12, false, textSecondary));
        }
        bodyContainer.addView(listSlot);

        if (col.sources == null || col.sources.isEmpty()) {
            listSlot.addView(label("No catalogs linked inside this collection.", 12, false, textSecondary));
            return;
        }

        LibraryStore.AddonCollectionGroup group = groupOfFolder(col);
        if (useTabbedView(col, group)) {
            renderFolderTabs(listSlot, col, group == null || group.showAllTab);
            return;
        }

        for (LibraryStore.CatalogSourceRef rawSrc : col.sources) {
            String targetUrl = resolveAddonUrlForSource(rawSrc, col.addonManifestUrl);
            if (targetUrl.isEmpty()) {
                listSlot.addView(label("Missing addon for catalog " + rawSrc.catalogId, 12, false, textSecondary));
                continue;
            }
            if (rawSrc.catalogId.startsWith("__meta__:")) {
                final LinearLayout secSlot = new LinearLayout(this);
                secSlot.setOrientation(LinearLayout.VERTICAL);
                listSlot.addView(secSlot);
                String[] parts = rawSrc.catalogId.split(":", 3);
                String mType = parts.length > 1 ? parts[1] : rawSrc.type;
                String mId = parts.length > 2 ? parts[2] : col.id;
                secSlot.addView(label("Loading collection items...", 12, false, textSecondary));
                safeTapExec(() -> {
                    StremioClient.Result<JSONObject> res = client.fetchMeta(targetUrl, mType, mId);
                    JSONObject meta = (res != null && res.data != null) ? res.data.optJSONObject("meta") : null;
                    main.post(() -> {
                        if (isFinishing() || isDestroyed() || !secSlot.isAttachedToWindow()) return;
                        secSlot.removeAllViews();
                        if (meta == null) {
                            secSlot.addView(label("Could not load collection details.", 12, false, textSecondary));
                            return;
                        }
                        JSONArray nested = meta.optJSONArray("catalogSources");
                        if (nested == null) nested = meta.optJSONArray("sources");
                        if (nested == null) nested = meta.optJSONArray("catalogs");
                        if (nested != null && nested.length() > 0) {
                            for (int i = 0; i < nested.length(); i++) {
                                JSONObject so = nested.optJSONObject(i);
                                if (so == null) continue;
                                LibraryStore.CatalogSourceRef ns = new LibraryStore.CatalogSourceRef();
                                ns.addonId = so.optString("addonId", "");
                                ns.addonUrl = so.optString("addonUrl", so.optString("manifestUrl", ""));
                                ns.catalogId = so.optString("catalogId", so.optString("id", ""));
                                ns.type = so.optString("type", "all");
                                ns.label = so.optString("label", so.optString("name", ns.catalogId));
                                ns.genre = so.optString("genre", "");
                                if ("none".equalsIgnoreCase(ns.genre)) ns.genre = "";
                                if (!ns.catalogId.isEmpty()) {
                                    String resolved = resolveAddonUrlForSource(ns, targetUrl);
                                    for (LibraryStore.CatalogSourceRef exp : expandSourceRef(ns, resolved)) {
                                        LinearLayout inner = new LinearLayout(this);
                                        inner.setOrientation(LinearLayout.VERTICAL);
                                        secSlot.addView(inner);
                                        loadSourceCatalogIntoSlot(inner, exp, resolved);
                                    }
                                }
                            }
                        } else {
                            JSONArray videos = meta.optJSONArray("videos");
                            if (videos != null && videos.length() > 0) {
                                List<JSONObject> items = new ArrayList<>();
                                for (int i = 0; i < videos.length(); i++) {
                                    JSONObject v = videos.optJSONObject(i);
                                    if (v != null) items.add(v);
                                }
                                renderPosterGrid(secSlot, items, "movie", null);
                            } else {
                                secSlot.addView(label("This collection has no linked catalogs yet.", 12, false, textSecondary));
                            }
                        }
                    });
                });
            } else {
                for (LibraryStore.CatalogSourceRef src : expandSourceRef(rawSrc, targetUrl)) {
                    final LinearLayout secSlot = new LinearLayout(this);
                    secSlot.setOrientation(LinearLayout.VERTICAL);
                    listSlot.addView(secSlot);
                    loadSourceCatalogIntoSlot(secSlot, src, targetUrl);
                }
            }
        }
    }

    private String sourceTitle(LibraryStore.CatalogSourceRef src, String addonUrl, boolean withAddon) {
        String title = (src.label != null && !src.label.isEmpty() && !src.label.equals(src.catalogId))
            ? src.label
            : CatalogNames.fromId(src.catalogId) + " · " + ("series".equals(src.type) ? "Series" : "Movies");
        // Improve label using matching addon manifest if available
        for (LoadedAddon a : addons) {
            if (!a.manifestUrl.equals(addonUrl)) continue;
            JSONArray cats = a.manifest.optJSONArray("catalogs");
            for (int i = 0; cats != null && i < cats.length(); i++) {
                JSONObject c = cats.optJSONObject(i);
                if (c != null && src.catalogId.equals(c.optString("id", "")) && src.type.equals(c.optString("type", ""))) {
                    title = c.optString("name", title) + (withAddon ? " · " + a.name : "");
                    break;
                }
            }
            break;
        }
        return src.genre != null && !src.genre.isEmpty() ? title + " · " + src.genre : title;
    }

    // ---- Tabbed collection view ----
    private static final int FOLDER_PAGE = 30;
    private final java.util.Map<String, Integer> folderTabChoice = new java.util.HashMap<>();

    private static final class FolderTab {
        String label;
        List<JSONObject> items = new ArrayList<>();
        String error;
        boolean loading = true;
    }

    private LibraryStore.AddonCollectionGroup groupOfFolder(LibraryStore.AddonCollectionFolder col) {
        for (LibraryStore.AddonCollectionGroup g : getAllCollectionGroups()) {
            for (LibraryStore.AddonCollectionFolder f : g.folders) {
                if (f == col || (f.id != null && f.id.equals(col.id))) return g;
            }
        }
        return null;
    }

    private boolean useTabbedView(LibraryStore.AddonCollectionFolder col, LibraryStore.AddonCollectionGroup group) {
        for (LibraryStore.CatalogSourceRef src : col.sources) {
            if (src.catalogId.startsWith("__meta__:")) return false; // these list their catalogs later
        }
        String choice = libraryStore.getFolderView();
        if ("tabs".equals(choice)) return true;
        if ("rows".equals(choice)) return false;
        String mode = group != null && group.viewMode != null ? group.viewMode : "";
        // Nuvio's default is the tabbed grid
        return !"ROWS".equalsIgnoreCase(mode) && !"FOLLOW_LAYOUT".equalsIgnoreCase(mode);
    }

    private void renderFolderTabs(LinearLayout parent, LibraryStore.AddonCollectionFolder col, boolean showAll) {
        List<FolderTab> tabs = new ArrayList<>();
        List<LibraryStore.CatalogSourceRef> sources = new ArrayList<>();
        List<String> urls = new ArrayList<>();
        for (LibraryStore.CatalogSourceRef raw : col.sources) {
            String url = resolveAddonUrlForSource(raw, col.addonManifestUrl);
            if (url.isEmpty()) continue;
            for (LibraryStore.CatalogSourceRef src : expandSourceRef(raw, url)) {
                sources.add(src);
                urls.add(url);
                FolderTab tab = new FolderTab();
                tab.label = sourceTitle(src, url, false);
                tabs.add(tab);
            }
        }
        if (tabs.isEmpty()) {
            parent.addView(label("Enable the addon this collection uses.", 12, false, textSecondary));
            return;
        }
        // Movie and series lists often share a name, so say which is which
        List<String> names = new ArrayList<>();
        for (FolderTab tab : tabs) names.add(tab.label);
        for (int i = 0; i < tabs.size(); i++) {
            if (java.util.Collections.frequency(names, names.get(i)) > 1) {
                tabs.get(i).label += "series".equals(sources.get(i).type) ? " · Series" : " · Movies";
            }
        }

        final boolean hasAll = showAll && tabs.size() > 1;
        final int count = tabs.size() + (hasAll ? 1 : 0);
        final String key = col.id != null ? col.id : col.title;
        Integer remembered = folderTabChoice.get(key);
        final int[] selected = {remembered != null && remembered < count ? remembered : 0};
        final int[] limit = {FOLDER_PAGE};

        HorizontalScrollView hsv = new HorizontalScrollView(this);
        hsv.setHorizontalScrollBarEnabled(false);
        hsv.setNestedScrollingEnabled(false);
        LinearLayout bar = new LinearLayout(this);
        bar.setPadding(0, dp(8), 0, dp(12));
        hsv.addView(bar);
        parent.addView(hsv);
        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        parent.addView(content);

        TextView[] chips = new TextView[count];
        Runnable[] show = new Runnable[1];
        show[0] = () -> {
            for (int i = 0; i < count; i++) {
                boolean on = i == selected[0];
                chips[i].setTextColor(on ? bgColor : textPrimary);
                chips[i].setBackground(roundedBg(on ? textPrimary : surfaceColor, 18, 0, 0));
            }
            content.removeAllViews();
            List<JSONObject> items;
            boolean loading = false;
            String error = null;
            if (hasAll && selected[0] == 0) {
                List<List<JSONObject>> lists = new ArrayList<>();
                for (FolderTab tab : tabs) {
                    lists.add(tab.items);
                    loading |= tab.loading;
                    if (error == null) error = tab.error;
                }
                items = roundRobin(lists);
            } else {
                FolderTab tab = tabs.get(selected[0] - (hasAll ? 1 : 0));
                items = tab.items;
                loading = tab.loading;
                error = tab.error;
            }
            if (items.isEmpty()) {
                String message = loading ? "Loading..."
                    : (error != null ? "Could not load (" + error + ")." : "Nothing here yet.");
                TextView note = label(message, 12, false, textSecondary);
                note.setGravity(Gravity.CENTER);
                content.addView(note, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(164)));
                return;
            }
            renderPosterGrid(content, items.subList(0, Math.min(limit[0], items.size())), "movie", null);
            if (items.size() > limit[0]) {
                Button more = outlineButton("Show more");
                more.setOnClickListener(v -> {
                    limit[0] += FOLDER_PAGE;
                    show[0].run();
                });
                content.addView(more, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(40)));
            }
            PosterLoader.scheduleVisibilityCheck();
        };

        for (int i = 0; i < count; i++) {
            final int index = i;
            TextView chip = label(hasAll && i == 0 ? "All" : tabs.get(i - (hasAll ? 1 : 0)).label, 12, true, textPrimary);
            chip.setPadding(dp(14), dp(9), dp(14), dp(9));
            chip.setOnClickListener(v -> {
                if (selected[0] == index) return;
                selected[0] = index;
                limit[0] = FOLDER_PAGE;
                folderTabChoice.put(key, index);
                show[0].run();
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.setMargins(0, 0, dp(8), 0);
            bar.addView(chip, lp);
            chips[i] = chip;
        }
        show[0].run();

        final int[] pending = {tabs.size()};
        for (int i = 0; i < tabs.size(); i++) {
            final int tabIndex = i;
            final FolderTab tab = tabs.get(i);
            final LibraryStore.CatalogSourceRef src = sources.get(i);
            final String url = urls.get(i);
            safeCatalogExec(() -> {
                String genre = src.genre != null && !src.genre.isEmpty() ? src.genre : null;
                StremioClient.Result<JSONObject> res = client.fetchCatalog(url, src.type, src.catalogId, genre, null);
                JSONArray metas = (res != null && res.data != null) ? res.data.optJSONArray("metas") : null;
                main.post(() -> {
                    if (isFinishing() || isDestroyed() || !content.isAttachedToWindow()) return;
                    tab.loading = false;
                    pending[0]--;
                    if (metas != null) {
                        for (JSONObject m : visibleMetas(metas)) {
                            try {
                                if (m.optString("type", "").isEmpty()) m.put("type", src.type);
                            } catch (org.json.JSONException ignored) {}
                            tab.items.add(m);
                        }
                    } else if (res != null) {
                        tab.error = res.error;
                    }
                    // "All" mixes every list, so redraw it once they are in rather than on each one
                    boolean onAll = hasAll && selected[0] == 0;
                    if (onAll ? (pending[0] == 0 || content.getChildCount() <= 1 && !tab.items.isEmpty())
                        : selected[0] - (hasAll ? 1 : 0) == tabIndex) {
                        show[0].run();
                    }
                });
            });
        }
    }

    /** One item from each list in turn, without repeats, like Nuvio's "All" tab. */
    private static List<JSONObject> roundRobin(List<List<JSONObject>> lists) {
        List<JSONObject> out = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        boolean more = true;
        for (int i = 0; more; i++) {
            more = false;
            for (List<JSONObject> list : lists) {
                if (i >= list.size()) continue;
                more = true;
                JSONObject m = list.get(i);
                if (seen.add(m.optString("type", "") + ":" + m.optString("id", ""))) out.add(m);
            }
        }
        return out;
    }

    private void loadSourceCatalogIntoSlot(LinearLayout slot, LibraryStore.CatalogSourceRef src, String addonUrl) {
        final String genre = src.genre != null && !src.genre.isEmpty() ? src.genre : null;
        final String displayTitle = sourceTitle(src, addonUrl, true);
        slot.removeAllViews();
        slot.addView(sectionHeader(displayTitle));
        TextView placeholder = label("Loading...", 12, false, textSecondary);
        placeholder.setGravity(Gravity.CENTER);
        placeholder.setBackground(roundedBg(surfaceColor, 10, 0, 0));
        slot.addView(placeholder, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(164)));

        safeCatalogExec(() -> {
            StremioClient.Result<JSONObject> res = client.fetchCatalog(addonUrl, src.type, src.catalogId, genre, null);
            JSONArray metas = (res != null && res.data != null) ? res.data.optJSONArray("metas") : null;
            main.post(() -> {
                if (isFinishing() || isDestroyed() || !slot.isAttachedToWindow()) return;
                slot.removeAllViews();
                if (res != null && res.error != null && (metas == null || metas.length() == 0)) {
                    slot.addView(sectionHeader(displayTitle));
                    slot.addView(label("Could not load catalog (" + res.error + "). Check that the matching addon is enabled.", 11, false, textSecondary));
                    return;
                }
                if (metas == null || metas.length() == 0) {
                    slot.setVisibility(View.GONE);
                    return;
                }
                slot.addView(sectionHeader(displayTitle));
                List<JSONObject> items = visibleMetas(metas);
                renderShelfItems(slot, items, src.type);
                PosterLoader.scheduleVisibilityCheck();
            });
        });
    }

    private void showImportCollectionsDialog() {
        LinearLayout wrap = new LinearLayout(this);
        wrap.setOrientation(LinearLayout.VERTICAL);
        wrap.setPadding(dp(16), dp(12), dp(16), dp(4));

        wrap.addView(label("Paste a Collections JSON URL or raw JSON text, or pick a .json file:", 12, false, textSecondary));
        wrap.addView(spacer(8));

        EditText input = new EditText(this);
        input.setHint("https://.../collections.json  or  [ { \"title\": ... } ]");
        input.setMinLines(3);
        input.setMaxLines(6);
        input.setTextSize(12f);
        input.setTextColor(textPrimary);
        input.setHintTextColor(textSecondary);
        input.setBackground(roundedBg(surfaceColor, 10, dividerColor, 1));
        input.setPadding(dp(10), dp(8), dp(10), dp(8));
        wrap.addView(input);

        AlertDialog d = new AlertDialog.Builder(this)
            .setTitle("Import Collections")
            .setView(wrap)
            .setPositiveButton("Import", (dlg, w) -> {
                String text = input.getText().toString().trim();
                if (text.isEmpty()) return;
                if (text.startsWith("https://") || text.startsWith("http://")) {
                    Toast.makeText(this, "Fetching collections...", Toast.LENGTH_SHORT).show();
                    safeTapExec(() -> {
                        StremioClient.Result<String> res = client.fetchRawJsonUrl(text);
                        List<LibraryStore.AddonCollectionGroup> parsed = (res.data != null)
                            ? LibraryStore.parseNuvioCollectionsJson(res.data, "Imported Collections", "", "imported")
                            : new ArrayList<>();
                        if (!parsed.isEmpty()) libraryStore.addImportedCollectionGroups(parsed);
                        main.post(() -> {
                            if (isFinishing() || isDestroyed()) return;
                            if (res.error != null) {
                                Toast.makeText(this, res.error, Toast.LENGTH_LONG).show();
                            } else if (parsed.isEmpty()) {
                                Toast.makeText(this, "No valid collections found at URL.", Toast.LENGTH_LONG).show();
                            } else {
                                int n = 0;
                                for (LibraryStore.AddonCollectionGroup g : parsed) n += g.folders.size();
                                Toast.makeText(this, "Imported " + n + " collection covers!", Toast.LENGTH_SHORT).show();
                                renderActiveTab();
                            }
                        });
                    });
                } else {
                    List<LibraryStore.AddonCollectionGroup> parsed =
                        LibraryStore.parseNuvioCollectionsJson(text, "Imported Collections", "", "imported");
                    if (parsed.isEmpty()) {
                        Toast.makeText(this, "Invalid collections JSON.", Toast.LENGTH_LONG).show();
                    } else {
                        libraryStore.addImportedCollectionGroups(parsed);
                        int n = 0;
                        for (LibraryStore.AddonCollectionGroup g : parsed) n += g.folders.size();
                        Toast.makeText(this, "Imported " + n + " collection covers!", Toast.LENGTH_SHORT).show();
                        renderActiveTab();
                    }
                }
            })
            .setNeutralButton("Pick file", (dlg, w) -> {
                try {
                    Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
                    i.addCategory(Intent.CATEGORY_OPENABLE);
                    i.setType("*/*");
                    startActivityForResult(i, REQ_IMPORT_COLLECTIONS);
                } catch (Throwable t) {
                    Toast.makeText(this, "File picker unavailable.", Toast.LENGTH_SHORT).show();
                }
            })
            .setNegativeButton("Cancel", null)
            .create();
        d.show();
    }

    // ==================== DETAILS PAGE (NUVIO STYLE) & COLLECTIONS ====================
    private static final class AddonStreamResult {
        final String addonName;
        final StremioClient.Result<StremioClient.StreamBatch> result;

        AddonStreamResult(String addonName, StremioClient.Result<StremioClient.StreamBatch> result) {
            this.addonName = addonName;
            this.result = result;
        }
    }

    private static final class DetailsPageState {
        final String metaId;
        final String type;
        String title;
        String poster;
        String background;
        String year;
        String rating;
        String runtime = "";
        String description;
        final List<String> genres = new ArrayList<>();
        final List<JSONObject> sortedEpisodes = new ArrayList<>();
        final List<Integer> seasons = new ArrayList<>();
        int selectedSeason = 1;
        String selectedVideoId;
        String selectedEpisodeLabel;
        String selectedNextVideoId;
        boolean synopsisExpanded = false;
        String imdbId = "";
        boolean metaLoading = true;

        int streamRequestGen = 0;
        boolean streamsLoading = false;
        int skippedNonHttp = 0;
        int skippedTorrents = 0;
        int skippedExternal = 0;
        int streamAddonsTotal = 0;
        int streamAddonsDone = 0;
        String activeStreamFilter = "All";
        final List<StremioClient.StreamCandidate> streams = new ArrayList<>();
        final List<String> streamErrors = new ArrayList<>();
        final List<Future<?>> activeStreamFutures = new ArrayList<>();

        // Active view handles (rebuilt on renderDetailsPage)
        ImageView backdropIv;
        TextView titleTv;
        LinearLayout metaRow;
        TextView genreTv;
        LinearLayout rateRow;
        DetailsSheet sheet;
        ScrollView sheetBody;
        boolean sheetOpen = false;
        int sheetScrollY = 0;
        TextView descTv;
        LinearLayout saveBtn;
        LinearLayout watchMarkBtn;
        LinearLayout rateBtn;
        LinearLayout playBtn;
        LinearLayout sourcesSection;
        TextView sourcesEpTag;
        TextView sourcesStatusTv;
        final List<StremioClient.StreamCandidate> externals = new ArrayList<>();
        String preferredVideoId; // episode to select once the list arrives
        final java.util.Map<String, String> addonReport = new java.util.LinkedHashMap<>();
        HorizontalScrollView sortChipScroll;
        LinearLayout sortChipRow;
        HorizontalScrollView filterChipScroll;
        LinearLayout filterChipRow;
        LinearLayout sourcesListWrap;
        LinearLayout episodesSlot;

        DetailsPageState(String metaId, String type, String title, String poster, String background,
                         String year, String rating, String description) {
            this.metaId = metaId;
            this.type = type != null && !type.isEmpty() ? type : "movie";
            this.title = title != null ? title : "";
            this.poster = poster != null ? poster : "";
            this.background = background != null ? background : "";
            this.year = year != null ? year : "";
            this.rating = rating != null ? rating : "";
            this.description = description != null ? description : "";
            this.selectedVideoId = "series".equals(this.type) ? null : metaId;
        }
    }

    private void cancelActiveDetailsRequests() {
        detailsGeneration++;
        synchronized (activeDetailsFutures) {
            for (Future<?> f : activeDetailsFutures) {
                try { f.cancel(true); } catch (Throwable ignored) {}
            }
            activeDetailsFutures.clear();
        }
        DetailsPageState st = activeDetails;
        if (st != null) cancelDetailsStreamRequests(st);
    }

    private void cancelDetailsStreamRequests(DetailsPageState st) {
        if (st == null) return;
        st.streamRequestGen++;
        synchronized (st.activeStreamFutures) {
            for (Future<?> f : st.activeStreamFutures) {
                try { f.cancel(true); } catch (Throwable ignored) {}
            }
            st.activeStreamFutures.clear();
        }
    }

    private void closeDetailsPage() {
        cancelActiveDetailsRequests();
        finishPullToRefresh();
        activeDetails = null;
        renderActiveTab();
    }

    private void openDetailsDialog(String metaId, String type, String fallbackName, String fallbackPoster) {
        openDetailsDialog(metaId, type, fallbackName, fallbackPoster, null);
    }

    // ==================== INSTANT PLAY (SKIP DETAILS UNDER USER RULES) ====================

    private void openCardTarget(
        String metaId, String type, String fallbackName, String fallbackPoster, JSONObject preview,
        boolean fromContinueWatching, String resumeVideoId, String resumeEpisodeLabel
    ) {
        String safeType = (type != null && !type.isEmpty()) ? type : "movie";
        if (shouldInstantPlay(safeType, fromContinueWatching)) {
            if (libraryStore.getInstantPlayWifiOnly() && !isOnUnmeteredNetwork()) {
                Toast.makeText(this, "Mobile data detected — opening Details (Wi-Fi only Instant Play).", Toast.LENGTH_SHORT).show();
                openDetailsDialog(metaId, safeType, fallbackName, fallbackPoster, preview);
                return;
            }
            startInstantPlay(metaId, safeType, fallbackName, fallbackPoster, preview, resumeVideoId, resumeEpisodeLabel);
            return;
        }
        openDetailsDialog(metaId, safeType, fallbackName, fallbackPoster, preview);
    }

    private boolean shouldInstantPlay(String type, boolean fromContinueWatching) {
        if (libraryStore == null || !libraryStore.getInstantPlayEnabled()) return false;
        String scope = libraryStore.getInstantPlayScope();
        if ("all".equals(scope)) return true;
        if ("movies".equals(scope)) return fromContinueWatching || !"series".equalsIgnoreCase(type);
        // "continue" (default)
        return fromContinueWatching;
    }

    private boolean isOnUnmeteredNetwork() {
        try {
            ConnectivityManager cm = (ConnectivityManager) getSystemService(Context.CONNECTIVITY_SERVICE);
            if (cm == null) return true;
            Network active = cm.getActiveNetwork();
            if (active == null) return false;
            NetworkCapabilities caps = cm.getNetworkCapabilities(active);
            if (caps == null) return false;
            return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
                || caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
                || caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET);
        } catch (Throwable ignored) {
            return true;
        }
    }

    private int instantPlayAddonPriority(String addonName, List<String> preferredAddons) {
        if (preferredAddons == null || preferredAddons.isEmpty()) return 0;
        String target = addonName != null ? addonName.trim().toLowerCase(java.util.Locale.US) : "";
        for (int i = 0; i < preferredAddons.size(); i++) {
            String p = preferredAddons.get(i);
            if (p != null && target.equals(p.trim().toLowerCase(java.util.Locale.US))) {
                return i;
            }
        }
        return Integer.MAX_VALUE;
    }

    private void sortInstantPlayCandidates(
        List<StremioClient.StreamCandidate> list,
        List<String> preferredAddons,
        List<String> preferredLanguages,
        List<String> allowedQualities
    ) {
        final String sortMode = libraryStore.getStreamSort();
        list.sort((a, b) -> {
            int p2p = Boolean.compare(StreamFilter.isTorrentStream(a), StreamFilter.isTorrentStream(b));
            if (p2p != 0) return p2p;
            int pa = instantPlayAddonPriority(a.addonName, preferredAddons);
            int pb = instantPlayAddonPriority(b.addonName, preferredAddons);
            if (pa != pb) return Integer.compare(pa, pb);
            int la = InstantPlayRules.languagePriority(a.languages, preferredLanguages);
            int lb = InstantPlayRules.languagePriority(b.languages, preferredLanguages);
            if (la != lb) return Integer.compare(la, lb);
            if ("priority".equals(sortMode) && a.priority != b.priority) return Integer.compare(a.priority, b.priority);
            int qa = InstantPlayRules.qualityPriority(a.quality, allowedQualities);
            int qb = InstantPlayRules.qualityPriority(b.quality, allowedQualities);
            if (qa != qb) return Integer.compare(qa, qb);
            if ("size".equals(sortMode)) {
                return Long.compare(
                    a.sizeBytes <= 0 ? Long.MAX_VALUE : a.sizeBytes,
                    b.sizeBytes <= 0 ? Long.MAX_VALUE : b.sizeBytes
                );
            } else if ("addon".equals(sortMode)) {
                String an = a.addonName != null ? a.addonName.toLowerCase(java.util.Locale.US) : "";
                String bn = b.addonName != null ? b.addonName.toLowerCase(java.util.Locale.US) : "";
                return an.compareTo(bn);
            } else {
                return Integer.compare(qualityRank(b.quality), qualityRank(a.quality));
            }
        });
    }

    private String describeInstantPlayRules() {
        List<String> parts = new ArrayList<>();
        List<String> quals = libraryStore.getInstantPlayQualities();
        if (!quals.isEmpty()) {
            List<String> qLabels = new ArrayList<>();
            for (String q : quals) qLabels.add(instantPlayQualityLabel(q));
            parts.add(TextUtils.join(" → ", qLabels));
        }
        List<String> langs = libraryStore.getInstantPlayLanguages();
        if (!langs.isEmpty()) {
            List<String> lLabels = new ArrayList<>();
            for (String l : langs) lLabels.add(l.toUpperCase(java.util.Locale.US));
            parts.add(TextUtils.join(" → ", lLabels) + (libraryStore.getInstantPlayRequireLang() ? " (req)" : ""));
        }
        double maxGb = libraryStore.getInstantPlayMaxSizeGbDouble();
        if (maxGb > 0.0) parts.add("≤ " + formatSizeGb(maxGb) + " GB");
        List<String> addonsPref = libraryStore.getInstantPlayAddons();
        if (!addonsPref.isEmpty()) parts.add(TextUtils.join(" → ", addonsPref));
        if (libraryStore.getInstantPlayWifiOnly()) parts.add("Wi-Fi");
        if (parts.isEmpty()) return "Best available stream";
        return TextUtils.join(" · ", parts);
    }

    private void showInstantPlayOverlay(
        String title, String subtitle, String metaId, String type, String fallbackName, String fallbackPoster, JSONObject preview
    ) {
        dismissInstantPlayOverlay();
        FrameLayout scrim = new FrameLayout(this);
        scrim.setBackgroundColor(Color.argb(198, 0, 0, 0));
        scrim.setClickable(true);
        scrim.setFocusable(true);
        scrim.setOnClickListener(v -> {}); // absorb background taps

        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setGravity(Gravity.CENTER_HORIZONTAL);
        card.setPadding(dp(20), dp(18), dp(20), dp(14));
        card.setBackground(roundedBg(surfaceColor, materialMode ? 20 : 16, materialMode ? 0 : dividerColor, materialMode ? 0 : 1));

        ProgressBar spinner = new ProgressBar(this);
        spinner.setIndeterminateTintList(ColorStateList.valueOf(accentColor));
        LinearLayout.LayoutParams spLp = new LinearLayout.LayoutParams(dp(34), dp(34));
        spLp.bottomMargin = dp(12);
        card.addView(spinner, spLp);

        TextView head = label(
            "Instant Play · " + (title != null && !title.isEmpty() ? title : "Loading…"),
            14, true, textPrimary
        );
        head.setSingleLine(true);
        head.setEllipsize(TextUtils.TruncateAt.END);
        head.setGravity(Gravity.CENTER);
        card.addView(head);

        instantPlayStatusTv = label(
            subtitle != null && !subtitle.isEmpty() ? subtitle : describeInstantPlayRules(),
            11, false, textSecondary
        );
        instantPlayStatusTv.setGravity(Gravity.CENTER);
        instantPlayStatusTv.setPadding(0, dp(4), 0, dp(14));
        card.addView(instantPlayStatusTv);

        LinearLayout btnRow = new LinearLayout(this);
        btnRow.setOrientation(LinearLayout.HORIZONTAL);
        btnRow.setGravity(Gravity.CENTER);

        Button detailsBtn = outlineButton("Open details");
        detailsBtn.setOnClickListener(v -> {
            cancelInstantPlay();
            openDetailsDialog(metaId, type, fallbackName, fallbackPoster, preview);
        });
        btnRow.addView(detailsBtn, marginRight(36, 8));

        Button cancelBtn = outlineButton("Cancel");
        cancelBtn.setOnClickListener(v -> cancelInstantPlay());
        btnRow.addView(cancelBtn, marginRight(36, 0));

        card.addView(btnRow);

        FrameLayout.LayoutParams cardLp = new FrameLayout.LayoutParams(
            Math.min(dp(320), getResources().getDisplayMetrics().widthPixels - dp(40)),
            ViewGroup.LayoutParams.WRAP_CONTENT,
            Gravity.CENTER
        );
        scrim.addView(card, cardLp);

        instantPlayOverlay = scrim;
        addContentView(scrim, new ViewGroup.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
        ));
    }

    private void dismissInstantPlayOverlay() {
        if (instantPlayOverlay != null) {
            ViewGroup parent = (ViewGroup) instantPlayOverlay.getParent();
            if (parent != null) parent.removeView(instantPlayOverlay);
            instantPlayOverlay = null;
            instantPlayStatusTv = null;
        }
    }

    private void cancelInstantPlay() {
        instantPlayGeneration++;
        synchronized (activeInstantPlayFutures) {
            for (Future<?> f : activeInstantPlayFutures) {
                try { f.cancel(true); } catch (Throwable ignored) {}
            }
            activeInstantPlayFutures.clear();
        }
        dismissInstantPlayOverlay();
    }

    private void fallbackToDetailsFromInstantPlay(
        int gen, String reason, String metaId, String type, String fallbackName, String fallbackPoster, JSONObject preview
    ) {
        fallbackToDetailsFromInstantPlay(gen, reason, metaId, type, fallbackName, fallbackPoster, preview, null);
    }

    private void fallbackToDetailsFromInstantPlay(
        int gen, String reason, String metaId, String type, String fallbackName, String fallbackPoster,
        JSONObject preview, String videoId
    ) {
        main.post(() -> {
            if (gen != instantPlayGeneration || isFinishing() || isDestroyed()) return;
            cancelInstantPlay();
            if (reason != null && !reason.isEmpty()) {
                Toast.makeText(this, reason, Toast.LENGTH_LONG).show();
            }
            openDetailsDialog(metaId, type, fallbackName, fallbackPoster, preview);
            // Show the sources of the episode that was about to play, not the default one
            if (activeDetails != null) activeDetails.preferredVideoId = videoId;
        });
    }

    private void startInstantPlay(
        String metaId, String type, String fallbackName, String fallbackPoster, JSONObject preview,
        String resumeVideoId, String resumeEpisodeLabel
    ) {
        if (metaId == null || metaId.isEmpty()) return;
        cancelInstantPlay();
        if (navSearchOpen) setNavSearchOpen(false, false);
        final int gen = instantPlayGeneration;

        String title = preview != null ? preview.optString("name", fallbackName) : fallbackName;
        String poster = preview != null ? preview.optString("poster", fallbackPoster) : fallbackPoster;
        final List<String> allowedQuals = libraryStore.getInstantPlayQualities();
        final InstantPlayRules rules = new InstantPlayRules(libraryStore);
        final long searchLimitMs = libraryStore.getInstantPlayTimeoutSec() * 1000L;
        final long preferredWaitMs = libraryStore.getInstantPlayPreferredWaitSec() * 1000L;
        final List<String> prefAddons = new ArrayList<>(libraryStore.getInstantPlayAddons());
        final List<String> prefLangs = libraryStore.getInstantPlayLanguages();

        showInstantPlayOverlay(
            title,
            "Finding stream · " + describeInstantPlayRules(),
            metaId, type, fallbackName, fallbackPoster, preview
        );

        safeStreamExec(() -> {
          try {
            String targetVideoId = (resumeVideoId != null && !resumeVideoId.isEmpty()) ? resumeVideoId : null;
            String targetEpisodeLabel = resumeEpisodeLabel;
            String targetNextVideoId = null;
            String targetImdbId = metaId.startsWith("tt") ? metaId
                : preview != null ? preview.optString("imdb_id", "") : "";
            String[] localEpIds = null;
            String[] localEpLabels = null;
            boolean[] localEpUnaired = null;
            Future<JSONObject> bgMetaFuture = null;

            // For series without a resume target, resolve episode list first
            if ("series".equals(type) && targetVideoId == null) {
                main.post(() -> {
                    if (gen == instantPlayGeneration && instantPlayStatusTv != null) {
                        instantPlayStatusTv.setText("Picking next episode…");
                    }
                });
                JSONObject meta = fetchBestMetaSyncForInstantPlay(metaId, type, gen);
                if (gen != instantPlayGeneration) return;
                if (meta == null) {
                    fallbackToDetailsFromInstantPlay(gen, "Couldn't load episodes — opening Details.", metaId, type, fallbackName, fallbackPoster, preview);
                    return;
                }
                String metaImdb = meta.optString("imdb_id", "");
                if (!metaImdb.isEmpty()) targetImdbId = metaImdb;
                JSONArray videos = meta.optJSONArray("videos");
                if (videos == null || videos.length() == 0) {
                    fallbackToDetailsFromInstantPlay(gen, "No episodes available — opening Details.", metaId, type, fallbackName, fallbackPoster, preview);
                    return;
                }
                List<JSONObject> eps = new ArrayList<>();
                for (int i = 0; i < videos.length(); i++) {
                    JSONObject o = videos.optJSONObject(i);
                    if (o == null) continue;
                    try {
                        if (!o.has("episode") && o.has("number")) o.put("episode", o.optInt("number"));
                        if (o.optString("id", "").isEmpty() && o.has("episode")) {
                            o.put("id", metaId + ":" + o.optInt("season", 1) + ":" + o.optInt("episode"));
                        }
                    } catch (Throwable ignored) {}
                    if (!o.optString("id", "").trim().isEmpty()) eps.add(o);
                }
                if (eps.isEmpty()) {
                    fallbackToDetailsFromInstantPlay(gen, "No playable episodes — opening Details.", metaId, type, fallbackName, fallbackPoster, preview);
                    return;
                }
                eps.sort((a, b) -> {
                    int sa = a.optInt("season", 1);
                    int sb = b.optInt("season", 1);
                    if (sa != sb) return Integer.compare(sa, sb);
                    return Integer.compare(a.optInt("episode", 0), b.optInt("episode", 0));
                });
                localEpIds = new String[eps.size()];
                localEpLabels = new String[eps.size()];
                localEpUnaired = new boolean[eps.size()];
                String today = new java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).format(new java.util.Date());
                int resumedIdx = -1;
                long resumedAt = 0L;
                int firstRegularAiredIdx = -1;
                int firstRegularAiredUnwatchedIdx = -1;
                int firstRegularIdx = -1;
                int firstRegularUnwatchedIdx = -1;
                int firstAiredUnwatchedIdx = -1;
                int firstUnwatchedIdx = -1;
                for (int i = 0; i < eps.size(); i++) {
                    JSONObject ep = eps.get(i);
                    int sNum = ep.optInt("season", 1);
                    int eNum = ep.optInt("episode", i + 1);
                    String eid = ep.optString("id", "");
                    localEpIds[i] = eid;
                    String released = ep.optString("released", "");
                    boolean unaired = released.length() >= 10 && released.substring(0, 10).compareTo(today) > 0;
                    localEpUnaired[i] = unaired;
                    localEpLabels[i] = "S" + sNum + "E" + eNum + " · " + ep.optString("title", "Episode " + eNum);
                    if (sNum > 0 && firstRegularIdx < 0) firstRegularIdx = i;
                    if (sNum > 0 && !unaired && firstRegularAiredIdx < 0) firstRegularAiredIdx = i;
                    if (!eid.isEmpty()) {
                        boolean watched = libraryStore.isWatched(eid);
                        long at = libraryStore.getProgressUpdatedAt(eid);
                        if (!watched && !unaired && at > resumedAt) { resumedIdx = i; resumedAt = at; }
                        if (!watched && firstUnwatchedIdx < 0) firstUnwatchedIdx = i;
                        if (!watched && !unaired && firstAiredUnwatchedIdx < 0) firstAiredUnwatchedIdx = i;
                        if (sNum > 0 && !watched && firstRegularUnwatchedIdx < 0) firstRegularUnwatchedIdx = i;
                        if (sNum > 0 && !watched && !unaired && firstRegularAiredUnwatchedIdx < 0) firstRegularAiredUnwatchedIdx = i;
                    }
                }
                int pickIdx = resumedIdx >= 0 ? resumedIdx
                    : (firstRegularAiredUnwatchedIdx >= 0 ? firstRegularAiredUnwatchedIdx
                    : (firstRegularAiredIdx >= 0 ? firstRegularAiredIdx
                    : (firstAiredUnwatchedIdx >= 0 ? firstAiredUnwatchedIdx
                    : (firstRegularUnwatchedIdx >= 0 ? firstRegularUnwatchedIdx
                    : (firstRegularIdx >= 0 ? firstRegularIdx
                    : (firstUnwatchedIdx >= 0 ? firstUnwatchedIdx : 0))))));
                targetVideoId = localEpIds[pickIdx];
                targetEpisodeLabel = localEpLabels[pickIdx];
                if (pickIdx + 1 < localEpIds.length) targetNextVideoId = localEpIds[pickIdx + 1];
            } else if ("series".equals(type) && targetVideoId != null && !tapExecutor.isShutdown()) {
                // Fetch series metadata in parallel so Skip Intro, Next Episode, and Episodes switcher work on resume
                try {
                    bgMetaFuture = tapExecutor.submit(() -> fetchBestMetaSyncForInstantPlay(metaId, type, gen));
                    synchronized (activeInstantPlayFutures) {
                        activeInstantPlayFutures.add(bgMetaFuture);
                    }
                } catch (Throwable ignored) {}
            } else if (targetVideoId == null) {
                targetVideoId = metaId;
            }

            if (targetVideoId == null || targetVideoId.isEmpty()) {
                if (bgMetaFuture != null) {
                    try { bgMetaFuture.cancel(true); } catch (Throwable ignored) {}
                    synchronized (activeInstantPlayFutures) { activeInstantPlayFutures.remove(bgMetaFuture); }
                }
                fallbackToDetailsFromInstantPlay(gen, "No playable ID — opening Details.", metaId, type, fallbackName, fallbackPoster, preview);
                return;
            }

            final List<LoadedAddon> lookup = addonsForLookup();
            if (targetImdbId.isEmpty() && !targetVideoId.startsWith("tt")) {
                JSONObject meta = fetchBestMetaSyncForInstantPlay(metaId, type, gen);
                if (meta != null) targetImdbId = meta.optString("imdb_id", "");
                if (gen != instantPlayGeneration) return;
            }
            final String imdbVideo = StremioClient.imdbVideoId(targetImdbId, type, targetVideoId, targetEpisodeLabel);
            List<LoadedAddon> streamAddons = new ArrayList<>();
            for (LoadedAddon addon : lookup) {
                if (!addonStore.isEnabled(addon.manifestUrl)) continue;
                if (!StremioClient.supportsResource(addon.manifest, "stream", type, targetVideoId)
                        && (imdbVideo == null
                        || !StremioClient.supportsResource(addon.manifest, "stream", type, imdbVideo))) continue;
                streamAddons.add(addon);
            }
            if (streamAddons.isEmpty()) {
                if (bgMetaFuture != null) {
                    try { bgMetaFuture.cancel(true); } catch (Throwable ignored) {}
                    synchronized (activeInstantPlayFutures) { activeInstantPlayFutures.remove(bgMetaFuture); }
                }
                fallbackToDetailsFromInstantPlay(
                    gen, "No stream addons match this title — opening Details.",
                    metaId, type, fallbackName, fallbackPoster, preview
                );
                return;
            }
            // Priority order: give the first addon the same head start as a preferred one
            if (prefAddons.isEmpty() && "priority".equals(libraryStore.getStreamSort())) {
                prefAddons.add(streamAddons.get(0).name);
            }
            if (!prefAddons.isEmpty()) {
                streamAddons.sort((a, b) -> Integer.compare(
                    instantPlayAddonPriority(a.name, prefAddons),
                    instantPlayAddonPriority(b.name, prefAddons)
                ));
            }
            int top = Integer.MAX_VALUE;
            for (LoadedAddon addon : streamAddons) {
                top = Math.min(top, instantPlayAddonPriority(addon.name, prefAddons));
            }
            final int topPriority = top;
            int remainingTopAddons = 0;
            if (!prefAddons.isEmpty() && topPriority != Integer.MAX_VALUE) {
                for (LoadedAddon addon : streamAddons) {
                    if (instantPlayAddonPriority(addon.name, prefAddons) == topPriority) remainingTopAddons++;
                }
            }

            final String fVideoId = targetVideoId;
            final String fInitEpLabel = targetEpisodeLabel;

            main.post(() -> {
                if (gen == instantPlayGeneration && instantPlayStatusTv != null) {
                    String what = (fInitEpLabel != null && !fInitEpLabel.isEmpty()) ? fInitEpLabel + " · " : "";
                    instantPlayStatusTv.setText(what + "Searching " + streamAddons.size() + " addon" + (streamAddons.size() == 1 ? "" : "s") + "…");
                }
            });

            CompletionService<AddonStreamResult> ecs = new ExecutorCompletionService<>(streamFanoutPool);
            List<Future<AddonStreamResult>> futures = new ArrayList<>();
            for (LoadedAddon addon : streamAddons) {
                final String aName = addon.name;
                final String aUrl = addon.manifestUrl;
                final String askId = StremioClient.supportsResource(addon.manifest, "stream", type, fVideoId)
                    ? fVideoId : imdbVideo;
                final boolean takesImdb = imdbVideo != null && !imdbVideo.equals(askId)
                    && StremioClient.supportsResource(addon.manifest, "stream", type, imdbVideo);
                Future<AddonStreamResult> f = ecs.submit(() -> {
                    StremioClient.Result<StremioClient.StreamBatch> res =
                        client.fetchHttpStreamsWithRetry(aUrl, aName, type, askId);
                    if (takesImdb && res.data != null && res.data.httpStreams.isEmpty()) {
                        StremioClient.Result<StremioClient.StreamBatch> again =
                            client.fetchHttpStreams(aUrl, aName, type, imdbVideo);
                        if (again.data != null && !again.data.httpStreams.isEmpty()) res = again;
                    }
                    return new AddonStreamResult(aName, res);
                });
                futures.add(f);
                synchronized (activeInstantPlayFutures) {
                    activeInstantPlayFutures.add(f);
                }
            }

            List<StremioClient.StreamCandidate> matched = new ArrayList<>();
            int totalFound = 0;
            int addonErrorCount = 0;
            // Slow scrapers need as long here as on the details page
            long hardDeadline = System.currentTimeMillis() + searchLimitMs;
            long firstMatchAt = 0L;

            for (int i = 0; i < futures.size(); i++) {
                if (gen != instantPlayGeneration) break;
                long waitUntil = hardDeadline;
                if (firstMatchAt > 0L) {
                    // Give the preferred addon a fair chance before settling for another one
                    long grace = remainingTopAddons > 0 ? preferredWaitMs
                        : (prefAddons.isEmpty() && prefLangs.isEmpty() ? 1200L : 2500L);
                    waitUntil = Math.min(hardDeadline, firstMatchAt + grace);
                }
                long rem = waitUntil - System.currentTimeMillis();
                if (rem <= 0L) break;
                try {
                    Future<AddonStreamResult> done = ecs.poll(Math.max(60L, rem), TimeUnit.MILLISECONDS);
                    if (done == null) break;
                    AddonStreamResult wrapped = done.get();
                    if (wrapped != null) {
                        if (!prefAddons.isEmpty() && instantPlayAddonPriority(wrapped.addonName, prefAddons) == topPriority) {
                            remainingTopAddons = Math.max(0, remainingTopAddons - 1);
                        }
                        if (wrapped.result != null && wrapped.result.data != null) {
                            for (StremioClient.StreamCandidate sc : wrapped.result.data.httpStreams) {
                                totalFound++;
                                if (rules.accepts(sc)) {
                                    matched.add(sc);
                                }
                            }
                        } else if (wrapped.result != null && wrapped.result.error != null) {
                            addonErrorCount++;
                        }
                    }
                    if (!matched.isEmpty()) {
                        if (firstMatchAt == 0L) firstMatchAt = System.currentTimeMillis();
                        boolean hasTopAddonMatch = false;
                        if (!prefAddons.isEmpty() && remainingTopAddons == 0) {
                            for (StremioClient.StreamCandidate sc : matched) {
                                if (instantPlayAddonPriority(sc.addonName, prefAddons) == topPriority) {
                                    hasTopAddonMatch = true;
                                    break;
                                }
                            }
                        }
                        // The preferred addon has answered with a match: nothing better is coming
                        if (hasTopAddonMatch) break;
                    }
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                    break;
                } catch (Throwable ignored) {
                    addonErrorCount++;
                }
            }

            for (Future<?> f : futures) {
                try { f.cancel(true); } catch (Throwable ignored) {}
            }
            synchronized (activeInstantPlayFutures) {
                activeInstantPlayFutures.removeAll(futures);
            }
            if (gen != instantPlayGeneration) {
                if (bgMetaFuture != null) {
                    try { bgMetaFuture.cancel(true); } catch (Throwable ignored) {}
                    synchronized (activeInstantPlayFutures) { activeInstantPlayFutures.remove(bgMetaFuture); }
                }
                return;
            }

            if (matched.isEmpty()) {
                if (bgMetaFuture != null) {
                    try { bgMetaFuture.cancel(true); } catch (Throwable ignored) {}
                    synchronized (activeInstantPlayFutures) { activeInstantPlayFutures.remove(bgMetaFuture); }
                }
                String reason = totalFound > 0
                    ? "No source passed your filters (" + rules.rejections() + "). Pick one below."
                    : (addonErrorCount > 0
                        ? "Stream lookup failed — opening Details."
                        : "No direct streams found — opening Details.");
                fallbackToDetailsFromInstantPlay(gen, reason, metaId, type, fallbackName, fallbackPoster, preview, fVideoId);
                return;
            }

            // Finish attaching parallel series metadata if resuming from Continue Watching
            if (bgMetaFuture != null) {
                try {
                    JSONObject meta = bgMetaFuture.get(1500L, TimeUnit.MILLISECONDS);
                    if (meta != null) {
                        String metaImdb = meta.optString("imdb_id", "");
                        if (!metaImdb.isEmpty()) targetImdbId = metaImdb;
                        JSONArray videos = meta.optJSONArray("videos");
                        if (videos != null && videos.length() > 0) {
                            List<JSONObject> eps = new ArrayList<>();
                            for (int i = 0; i < videos.length(); i++) {
                                JSONObject o = videos.optJSONObject(i);
                                if (o == null) continue;
                                try {
                                    if (!o.has("episode") && o.has("number")) o.put("episode", o.optInt("number"));
                                    if (o.optString("id", "").isEmpty() && o.has("episode")) {
                                        o.put("id", metaId + ":" + o.optInt("season", 1) + ":" + o.optInt("episode"));
                                    }
                                } catch (Throwable ignored) {}
                                if (!o.optString("id", "").trim().isEmpty()) eps.add(o);
                            }
                            eps.sort((a, b) -> {
                                int sa = a.optInt("season", 1);
                                int sb = b.optInt("season", 1);
                                if (sa != sb) return Integer.compare(sa, sb);
                                return Integer.compare(a.optInt("episode", 0), b.optInt("episode", 0));
                            });
                            if (!eps.isEmpty()) {
                                localEpIds = new String[eps.size()];
                                localEpLabels = new String[eps.size()];
                                localEpUnaired = new boolean[eps.size()];
                                String today = new java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).format(new java.util.Date());
                                int matchIdx = -1;
                                for (int i = 0; i < eps.size(); i++) {
                                    JSONObject ep = eps.get(i);
                                    int sNum = ep.optInt("season", 1);
                                    int eNum = ep.optInt("episode", i + 1);
                                    String eid = ep.optString("id", "");
                                    localEpIds[i] = eid;
                                    String released = ep.optString("released", "");
                                    localEpUnaired[i] = released.length() >= 10 && released.substring(0, 10).compareTo(today) > 0;
                                    localEpLabels[i] = "S" + sNum + "E" + eNum + " · " + ep.optString("title", "Episode " + eNum);
                                    if (targetVideoId.equals(eid)) matchIdx = i;
                                }
                                if (matchIdx >= 0) {
                                    if (targetEpisodeLabel == null || targetEpisodeLabel.isEmpty()) {
                                        targetEpisodeLabel = localEpLabels[matchIdx];
                                    }
                                    if (matchIdx + 1 < localEpIds.length) {
                                        targetNextVideoId = localEpIds[matchIdx + 1];
                                    }
                                }
                            }
                        }
                    }
                } catch (Throwable ignored) {
                    try { bgMetaFuture.cancel(true); } catch (Throwable ignored2) {}
                } finally {
                    synchronized (activeInstantPlayFutures) {
                        activeInstantPlayFutures.remove(bgMetaFuture);
                    }
                }
            }
            if (gen != instantPlayGeneration) return;

            sortInstantPlayCandidates(matched, prefAddons, prefLangs, allowedQuals);
            final StremioClient.StreamCandidate winner = matched.get(0);
            final String fEpLabel = targetEpisodeLabel;
            final String fNextVid = targetNextVideoId;
            final String fImdbId = targetImdbId;
            final String[] fEpIds = localEpIds;
            final String[] fEpLabels = localEpLabels;
            final boolean[] fEpUnaired = localEpUnaired;
            main.post(() -> {
                if (gen != instantPlayGeneration || isFinishing() || isDestroyed()) return;
                dismissInstantPlayOverlay();
                try {
                    Intent intent = new Intent(this, YouTubeStyledPlayerActivity.class);
                    intent.putExtra("stream_url", winner.url);
                    if (winner.proxyHeadersJson != null && !winner.proxyHeadersJson.isEmpty()) {
                        intent.putExtra("proxy_headers", winner.proxyHeadersJson);
                    }
                    intent.putExtra("meta_id", metaId);
                    intent.putExtra("media_type", type);
                    if (fImdbId != null && !fImdbId.isEmpty()) intent.putExtra("imdb_id", fImdbId);
                    intent.putExtra("video_id", fVideoId);
                    intent.putExtra("title", title != null ? title : fallbackName);
                    intent.putExtra("poster", poster != null ? poster : fallbackPoster);
                    if (preview != null) {
                        String pYear = preview.optString("year", preview.optString("releaseInfo", "")).trim();
                        if (!pYear.isEmpty()) intent.putExtra("year", pYear);
                    }
                    if (fEpLabel != null && !fEpLabel.isEmpty()) intent.putExtra("episode_label", fEpLabel);
                    if (fNextVid != null && !fNextVid.isEmpty()) intent.putExtra("next_video_id", fNextVid);
                    if ("series".equals(type) && fEpIds != null) {
                        intent.putExtra("episode_ids", fEpIds);
                        intent.putExtra("episode_labels", fEpLabels);
                        intent.putExtra("episode_unaired", fEpUnaired);
                    }
                    intent.putExtra("instant_play", true);
                    intent.putExtra("stream_addon", winner.addonName);
                    intent.putExtra("stream_quality", winner.quality);
                    if (StreamFilter.isTorrentStream(winner)) {
                        try {
                            Class.forName(TORRENT_MODULE_CLASS)
                                .getMethod("showConsentIfNeeded", Activity.class, Runnable.class)
                                .invoke(null, this, (Runnable) () -> {
                                    try { startActivity(intent); } catch (Throwable ignored) {}
                                });
                            return;
                        } catch (Throwable ignored) {
                            // Fall back to Details if TorrentModule is absent
                            fallbackToDetailsFromInstantPlay(
                                gen, "P2P module unavailable — opening Details.",
                                metaId, type, fallbackName, fallbackPoster, preview
                            );
                            return;
                        }
                    }
                    startActivity(intent);
                } catch (Throwable t) {
                    fallbackToDetailsFromInstantPlay(
                        gen, "Couldn't launch player — opening Details.",
                        metaId, type, fallbackName, fallbackPoster, preview
                    );
                }
            });
          } catch (Throwable t) {
            fallbackToDetailsFromInstantPlay(
                gen, "Instant Play couldn't start — opening Details.",
                metaId, type, fallbackName, fallbackPoster, preview
            );
          }
        });
    }

    private JSONObject fetchBestMetaSyncForInstantPlay(String metaId, String type, int gen) {
        List<LoadedAddon> metaAddons = new ArrayList<>();
        for (LoadedAddon addon : addonsForLookup()) {
            if (!addonStore.isEnabled(addon.manifestUrl)) continue;
            if (!StremioClient.supportsResource(addon.manifest, "meta", type, metaId)) continue;
            metaAddons.add(addon);
        }
        if (metaAddons.isEmpty()) return null;

        List<Future<StremioClient.Result<JSONObject>>> futures = new ArrayList<>();
        CompletionService<StremioClient.Result<JSONObject>> ecs = new ExecutorCompletionService<>(tapFanoutPool);
        for (LoadedAddon addon : metaAddons) {
            Future<StremioClient.Result<JSONObject>> f =
                ecs.submit(() -> client.fetchMeta(addon.manifestUrl, type, metaId));
            futures.add(f);
            synchronized (activeInstantPlayFutures) {
                activeInstantPlayFutures.add(f);
            }
        }
        JSONObject meta = null;
        long deadline = System.currentTimeMillis() + 10_000L;
        for (int i = 0; i < futures.size(); i++) {
            if (gen != instantPlayGeneration) break;
            long rem = deadline - System.currentTimeMillis();
            if (rem <= 0L) break;
            try {
                Future<StremioClient.Result<JSONObject>> done = ecs.poll(Math.max(50L, rem), TimeUnit.MILLISECONDS);
                if (done == null) break;
                StremioClient.Result<JSONObject> res = done.get();
                if (res != null && res.data != null) {
                    JSONObject m = res.data.optJSONObject("meta");
                    if (m != null && hasVideos(m)) { meta = m; break; }
                    if (meta == null) meta = m;
                }
            } catch (InterruptedException ie) {
                Thread.currentThread().interrupt();
                break;
            } catch (Throwable ignored) {}
        }
        for (Future<?> f : futures) {
            try { f.cancel(true); } catch (Throwable ignored) {}
        }
        synchronized (activeInstantPlayFutures) {
            activeInstantPlayFutures.removeAll(futures);
        }
        return meta;
    }

    /**
     * Opens a full-page Nuvio-style Details screen immediately with preview data
     * and auto-loads available HTTP stream sources right on the page (no popup or extra Play tap).
     */
    private void openDetailsDialog(String metaId, String type, String fallbackName, String fallbackPoster, JSONObject preview) {
        if (metaId == null || metaId.isEmpty()) return;
        cancelActiveDetailsRequests();

        String safeType = (type != null && !type.isEmpty()) ? type : "movie";
        String initTitle = preview != null ? preview.optString("name", fallbackName) : fallbackName;
        String initPoster = preview != null ? preview.optString("poster", fallbackPoster) : fallbackPoster;
        String initBg = preview != null ? preview.optString("background", "") : "";
        String initYear = preview != null ? preview.optString("releaseInfo", "") : "";
        String initRating = (preview != null && preview.has("imdbRating") && !preview.optString("imdbRating").isEmpty())
            ? "IMDb " + preview.optString("imdbRating") : "";
        String initDesc = preview != null ? preview.optString("description", "") : "";

        DetailsPageState st = new DetailsPageState(metaId, safeType, initTitle, initPoster, initBg, initYear, initRating, initDesc);
        if (preview != null) {
            JSONArray previewGenres = preview.optJSONArray("genres");
            if (previewGenres != null) {
                for (int i = 0; i < Math.min(4, previewGenres.length()); i++) {
                    String g = previewGenres.optString(i, "").trim();
                    if (!g.isEmpty()) st.genres.add(g);
                }
            }
        }
        if (metaId.startsWith("tt")) st.imdbId = metaId;
        else if (preview != null) st.imdbId = preview.optString("imdb_id", "");
        if (navSearchOpen) {
            if (!lastSearchQuery.isEmpty()) libraryStore.addRecentSearch(lastSearchQuery);
            setNavSearchOpen(false, false);
        }
        activeDetails = st;
        renderActiveTab();

        final int gen = detailsGeneration;
        startDetailsMetaLoad(st, gen);
        if (!"series".equals(st.type)) {
            startDetailsStreamLoad(st, gen);
        }
    }

    private static int withAlpha(int color, int alpha) {
        return Color.argb(alpha, Color.red(color), Color.green(color), Color.blue(color));
    }

    private static int mixColor(int from, int to, float amount) {
        return Color.rgb(
            Math.round(Color.red(from) + (Color.red(to) - Color.red(from)) * amount),
            Math.round(Color.green(from) + (Color.green(to) - Color.green(from)) * amount),
            Math.round(Color.blue(from) + (Color.blue(to) - Color.blue(from)) * amount));
    }

    /** A pill button in the details card: chips for sort, filter and season. */
    private Button detailsChip(String text, boolean active) {
        Button chip = new Button(this);
        chip.setText(text);
        chip.setAllCaps(false);
        chip.setTextSize(12.5f);
        chip.setTypeface(Typeface.DEFAULT_BOLD);
        chip.setTextColor(active ? onAccentColor : textPrimary);
        chip.setIncludeFontPadding(false);
        chip.setGravity(Gravity.CENTER);
        chip.setMinHeight(0);
        chip.setMinimumHeight(0);
        chip.setMinWidth(0);
        chip.setMinimumWidth(0);
        chip.setPadding(dp(16), 0, dp(16), 0);
        chip.setBackground(pressable(roundedBg(
            active ? accentColor : withAlpha(textPrimary, 18), 999,
            active ? 0 : withAlpha(textPrimary, 28), active ? 0 : 1)));
        chip.setStateListAnimator(null);
        return chip;
    }

    private void renderDetailsPage(DetailsPageState st) {
        if (st == null) return;
        if (st.sheetBody != null) st.sheetScrollY = st.sheetBody.getScrollY();

        // Artwork with the title over its lower edge
        FrameLayout hero = new FrameLayout(this);
        hero.setBackgroundColor(surfaceColor);

        ImageView backdrop = new ImageView(this);
        backdrop.setScaleType(ImageView.ScaleType.CENTER_CROP);
        String heroUrl = !st.background.isEmpty() ? st.background : st.poster;
        if (!heroUrl.isEmpty()) {
            int screenW = getResources().getDisplayMetrics().widthPixels;
            PosterLoader.load(backdrop, heroUrl, Math.min(screenW, 720), 0);
        }
        hero.addView(backdrop, new FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        st.backdropIv = backdrop;

        View scrim = new View(this);
        scrim.setBackground(new GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            new int[]{
                Color.argb(140, 0, 0, 0),
                Color.argb(0, 0, 0, 0),
                withAlpha(bgColor, 30),
                withAlpha(bgColor, 218),
                bgColor
            }
        ));
        hero.addView(scrim, new FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        TextView pageName = label("series".equals(st.type) ? "Series Details" : "Movie Details", 13, true, Color.WHITE);
        pageName.setGravity(Gravity.CENTER);
        pageName.setShadowLayer(dp(6), 0, 0, Color.argb(160, 0, 0, 0));
        FrameLayout.LayoutParams nameLp = new FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, dp(44), Gravity.TOP | Gravity.CENTER_HORIZONTAL);
        nameLp.topMargin = dp(12);
        hero.addView(pageName, nameLp);

        ImageView backBtn = new ImageView(this);
        backBtn.setImageDrawable(UiIcons.get("back", Color.WHITE));
        backBtn.setPadding(dp(10), dp(10), dp(10), dp(10));
        backBtn.setContentDescription("Back");
        backBtn.setBackground(pressable(roundedBg(Color.argb(120, 12, 12, 16), 22, 0, 0)));
        backBtn.setOnClickListener(v -> closeDetailsPage());
        FrameLayout.LayoutParams backLp = new FrameLayout.LayoutParams(dp(44), dp(44), Gravity.TOP | Gravity.START);
        backLp.setMargins(dp(12), dp(12), 0, 0);
        hero.addView(backBtn, backLp);

        LinearLayout info = new LinearLayout(this);
        info.setOrientation(LinearLayout.VERTICAL);
        info.setPadding(dp(28), 0, dp(28), 0);

        TextView titleTv = label("", 44, true, textPrimary);
        titleTv.setMaxLines(2);
        titleTv.setEllipsize(TextUtils.TruncateAt.END);
        titleTv.setIncludeFontPadding(false);
        titleTv.setShadowLayer(dp(14), 0, dp(4), withAlpha(bgColor, 170));
        info.addView(titleTv);
        st.titleTv = titleTv;
        setDetailsTitle(st);

        LinearLayout metaRow = new LinearLayout(this);
        metaRow.setOrientation(LinearLayout.HORIZONTAL);
        metaRow.setGravity(Gravity.CENTER_VERTICAL);
        metaRow.setPadding(0, dp(10), 0, 0);
        info.addView(metaRow);
        st.metaRow = metaRow;
        fillDetailsMeta(st);

        FrameLayout.LayoutParams infoLp = new FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM);
        infoLp.bottomMargin = dp(46);
        hero.addView(info, infoLp);

        // Rating, synopsis and genres, revealed by pulling the card down
        LinearLayout detail = new LinearLayout(this);
        detail.setOrientation(LinearLayout.VERTICAL);
        detail.setPadding(dp(28), dp(20), dp(28), dp(18));

        LinearLayout rateRow = new LinearLayout(this);
        rateRow.setOrientation(LinearLayout.HORIZONTAL);
        rateRow.setGravity(Gravity.CENTER_VERTICAL);
        rateRow.setPadding(0, 0, 0, dp(8));
        detail.addView(rateRow);
        st.rateRow = rateRow;
        fillDetailsRating(st);

        TextView descTv = label(
            !st.description.isEmpty() ? st.description : (st.metaLoading ? "Loading details…" : "No description available."),
            14, false, withAlpha(textPrimary, 204)
        );
        descTv.setMaxLines(st.synopsisExpanded ? 16 : 6);
        descTv.setEllipsize(TextUtils.TruncateAt.END);
        descTv.setLineSpacing(dp(5), 1.0f);
        descTv.setOnClickListener(v -> {
            st.synopsisExpanded = !st.synopsisExpanded;
            descTv.setMaxLines(st.synopsisExpanded ? 16 : 6);
        });
        detail.addView(descTv);
        st.descTv = descTv;

        TextView genreTv = label("", 12, false, accentColor);
        genreTv.setPadding(0, dp(10), 0, 0);
        detail.addView(genreTv);
        st.genreTv = genreTv;
        populateDetailsGenres(st);

        // The card
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable cardBg = new GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            new int[]{mixColor(bgColor, textPrimary, 0.11f), mixColor(bgColor, textPrimary, 0.045f),
                mixColor(bgColor, textPrimary, 0.045f)});
        float r = dp(34);
        cardBg.setCornerRadii(new float[]{r, r, r, r, 0, 0, 0, 0});
        cardBg.setStroke(dp(1), withAlpha(textPrimary, 40));
        card.setBackground(cardBg);
        card.setClipToOutline(true);

        FrameLayout handle = new FrameLayout(this);
        View grip = new View(this);
        grip.setBackground(roundedBg(withAlpha(textPrimary, 102), 2, 0, 0));
        handle.addView(grip, new FrameLayout.LayoutParams(dp(38), dp(4), Gravity.CENTER));
        handle.setContentDescription("Show or hide details");
        card.addView(handle, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(34)));

        ScrollView body = new ScrollView(this);
        body.setOverScrollMode(View.OVER_SCROLL_NEVER);
        body.setVerticalScrollBarEnabled(false);
        body.setClipToPadding(false);
        body.setPadding(0, 0, 0, navBodyBottomPadPx(true));
        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(dp(16), 0, dp(16), 0);
        body.addView(content);
        card.addView(body, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        st.sheetBody = body;

        // Play, then the round buttons
        LinearLayout actions = new LinearLayout(this);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        actions.setGravity(Gravity.CENTER_VERTICAL);
        actions.setPadding(dp(4), 0, dp(4), dp(20));
        content.addView(actions);

        LinearLayout playBtn = new LinearLayout(this);
        playBtn.setOrientation(LinearLayout.HORIZONTAL);
        playBtn.setGravity(Gravity.CENTER_VERTICAL);
        playBtn.setPadding(dp(5), 0, dp(6), 0);
        playBtn.setBackground(pressable(roundedBg(
            Color.argb(232, 52, 38, 33), 999, Color.argb(70, 232, 201, 142), 1)));
        ImageView playIcon = new ImageView(this);
        playIcon.setImageDrawable(UiIcons.get("play", Color.parseColor("#241812")));
        playIcon.setPadding(dp(8), dp(8), dp(8), dp(8));
        GradientDrawable gold = new GradientDrawable(
            GradientDrawable.Orientation.TL_BR,
            new int[]{Color.parseColor("#F8E7C0"), Color.parseColor("#D2AE72")});
        gold.setShape(GradientDrawable.OVAL);
        playIcon.setBackground(gold);
        playBtn.addView(playIcon, new LinearLayout.LayoutParams(dp(36), dp(36)));
        TextView playText = label("Play", 15, true, Color.WHITE);
        playText.setSingleLine(true);
        playText.setEllipsize(TextUtils.TruncateAt.END);
        playText.setGravity(Gravity.CENTER);
        playText.setPadding(dp(4), 0, dp(2), 0);
        playBtn.addView(playText, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        playBtn.setOnClickListener(v -> playBestSource(st));
        actions.addView(playBtn, new LinearLayout.LayoutParams(0, dp(46), 1f));
        st.playBtn = playBtn;

        st.saveBtn = actionTile(actions);
        st.saveBtn.setOnClickListener(v -> {
            LibraryStore.SavedItem si = makeSavedItem(st.metaId, st.type, st.title, st.poster, st.year, st.rating);
            boolean wasSaved = libraryStore.isSaved(st.metaId, st.type);
            libraryStore.toggleSaved(si);
            app.tubestream.extension.tracking.MediaRef ref =
                app.tubestream.extension.tracking.MediaRef.parse(st.metaId, null, st.type, st.title, st.year, st.imdbId);
            app.tubestream.extension.tracking.TrackerSyncManager.pushWatchlistAsync(ref, !wasSaved);
            refreshDetailsActionRow(st);
        });
        st.watchMarkBtn = actionTile(actions);
        st.watchMarkBtn.setOnClickListener(v -> {
            boolean next = !libraryStore.isWatched(st.metaId);
            libraryStore.setWatched(st.metaId, next);
            app.tubestream.extension.tracking.MediaRef ref =
                app.tubestream.extension.tracking.MediaRef.parse(st.metaId, null, st.type, st.title, st.year, st.imdbId);
            app.tubestream.extension.tracking.TrackerSyncManager.pushWatchedAsync(ref, next);
            refreshDetailsActionRow(st);
        });
        st.rateBtn = actionTile(actions);
        st.rateBtn.setOnClickListener(v -> showRatingDialog(st));
        if (app.tubestream.extension.cloudstream.CloudStreamBridge.hasEnabledExtensions()) {
            LinearLayout refine = actionTile(actions);
            setActionTile(refine, "search", "Fix match", false);
            refine.setOnClickListener(v -> showCloudstreamRefineMatchDialog(st));
        }
        setActionTiles(st);

        // Series: episodes first, their sources below
        LinearLayout epSlot = new LinearLayout(this);
        epSlot.setOrientation(LinearLayout.VERTICAL);
        content.addView(epSlot);
        st.episodesSlot = epSlot;

        LinearLayout sourcesSection = new LinearLayout(this);
        sourcesSection.setOrientation(LinearLayout.VERTICAL);
        // Tall enough that picking an episode can bring the sources to the top
        if ("series".equals(st.type)) sourcesSection.setMinimumHeight(dp(420));
        content.addView(sourcesSection);
        st.sourcesSection = sourcesSection;

        LinearLayout srcHeader = new LinearLayout(this);
        srcHeader.setOrientation(LinearLayout.HORIZONTAL);
        srcHeader.setGravity(Gravity.CENTER_VERTICAL);
        srcHeader.setPadding(dp(4), dp(4), dp(4), dp(12));

        TextView srcTitle = label("Sources", 19, true, textPrimary);
        srcHeader.addView(srcTitle);

        TextView srcEpTag = label("", 12, true, accentColor);
        srcEpTag.setPadding(dp(8), 0, dp(8), 0);
        srcEpTag.setSingleLine(true);
        srcEpTag.setEllipsize(TextUtils.TruncateAt.END);
        srcHeader.addView(srcEpTag, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        st.sourcesEpTag = srcEpTag;

        TextView srcStatus = label("", 12, false, textSecondary);
        srcStatus.setSingleLine(true);
        srcStatus.setGravity(Gravity.END);
        srcHeader.addView(srcStatus);
        st.sourcesStatusTv = srcStatus;

        sourcesSection.addView(srcHeader);

        HorizontalScrollView sortScroll = new HorizontalScrollView(this);
        sortScroll.setHorizontalScrollBarEnabled(false);
        sortScroll.setNestedScrollingEnabled(false);
        sortScroll.setOverScrollMode(View.OVER_SCROLL_NEVER);
        LinearLayout sortRow = new LinearLayout(this);
        sortRow.setOrientation(LinearLayout.HORIZONTAL);
        sortRow.setGravity(Gravity.CENTER_VERTICAL);
        sortRow.setPadding(dp(4), 0, 0, dp(10));
        sortScroll.addView(sortRow);
        sourcesSection.addView(sortScroll);
        st.sortChipScroll = sortScroll;
        st.sortChipRow = sortRow;

        HorizontalScrollView chipScroll = new HorizontalScrollView(this);
        chipScroll.setHorizontalScrollBarEnabled(false);
        chipScroll.setNestedScrollingEnabled(false);
        chipScroll.setOverScrollMode(View.OVER_SCROLL_NEVER);
        LinearLayout chipRow = new LinearLayout(this);
        chipRow.setOrientation(LinearLayout.HORIZONTAL);
        chipRow.setGravity(Gravity.CENTER_VERTICAL);
        chipRow.setPadding(dp(4), 0, 0, dp(10));
        chipScroll.addView(chipRow);
        sourcesSection.addView(chipScroll);
        st.filterChipScroll = chipScroll;
        st.filterChipRow = chipRow;

        LinearLayout sourcesWrap = new LinearLayout(this);
        sourcesWrap.setOrientation(LinearLayout.VERTICAL);
        sourcesSection.addView(sourcesWrap);
        st.sourcesListWrap = sourcesWrap;

        DetailsSheet sheet = new DetailsSheet(this, hero, backdrop, detail, card, handle, body);
        sheet.restore(st.sheetOpen);
        sheet.setOnOpenChanged(open -> st.sheetOpen = open);
        handle.setOnClickListener(v -> sheet.toggle());
        st.sheet = sheet;
        bodyContainer.addView(sheet, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        renderDetailsSources(st);
        if ("series".equals(st.type)) {
            renderDetailsEpisodes(st);
        }

        body.setOnScrollChangeListener((v, sx, sy, ox, oy) -> {
            st.sheetScrollY = sy;
            PosterLoader.scheduleVisibilityCheck();
            updateNavDockOnScroll(sy);
        });
        final int restoreY = st.sheetScrollY;
        if (restoreY > 0) body.post(() -> body.scrollTo(0, restoreY));
    }

    private LinearLayout actionTile(LinearLayout row) {
        LinearLayout tile = new LinearLayout(this);
        tile.setGravity(Gravity.CENTER);
        ImageView icon = new ImageView(this);
        tile.addView(icon, new LinearLayout.LayoutParams(dp(19), dp(19)));
        TextView text = label("", 14, true, textPrimary);
        text.setSingleLine(true);
        text.setGravity(Gravity.CENTER);
        text.setVisibility(View.GONE);
        tile.addView(text);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(46), dp(46));
        lp.leftMargin = dp(8);
        row.addView(tile, lp);
        return tile;
    }

    private void setActionTile(LinearLayout tile, String icon, String text, boolean on) {
        if (tile == null) return;
        int ink = on ? onAccentColor : textPrimary;
        ImageView iv = (ImageView) tile.getChildAt(0);
        iv.setImageDrawable(UiIcons.get(icon, ink));
        // A given rating shows its number instead of the star
        boolean number = text.endsWith("/10");
        TextView tv = (TextView) tile.getChildAt(1);
        tv.setText(number ? text.substring(0, text.length() - 3) : "");
        tv.setTextColor(ink);
        tv.setVisibility(number ? View.VISIBLE : View.GONE);
        iv.setVisibility(number ? View.GONE : View.VISIBLE);
        tile.setContentDescription(text);
        GradientDrawable circle = new GradientDrawable();
        circle.setShape(GradientDrawable.OVAL);
        circle.setColor(on ? accentColor : mixColor(bgColor, textPrimary, 0.12f));
        circle.setStroke(dp(1), on ? withAlpha(textPrimary, 60) : withAlpha(accentColor, 90));
        tile.setBackground(pressable(circle));
    }

    private void setActionTiles(DetailsPageState st) {
        boolean saved = libraryStore.isSaved(st.metaId, st.type);
        setActionTile(st.saveBtn, saved ? "bookmark_fill" : "bookmark", saved ? "Saved" : "Save", saved);
        boolean watched = libraryStore.isWatched(st.metaId);
        setActionTile(st.watchMarkBtn, "check", watched ? "Watched" : "Mark watched", watched);
        int userRating = libraryStore.getUserRating(st.metaId);
        setActionTile(st.rateBtn, userRating > 0 ? "star_fill" : "star", userRating > 0 ? userRating + "/10" : "Rate", userRating > 0);
    }

    private void showRatingDialog(DetailsPageState st) {
        int current = libraryStore.getUserRating(st.metaId);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(18), dp(14), dp(18), dp(8));

        AlertDialog dialog = new AlertDialog.Builder(this)
            .setTitle("Rate " + (st.title.isEmpty() ? "title" : st.title))
            .setView(box)
            .setNeutralButton(current > 0 ? "Remove rating" : null, (d, w) -> {
                libraryStore.setUserRating(st.metaId, st.type, st.title, st.year, 0);
                app.tubestream.extension.tracking.MediaRef ref =
                    app.tubestream.extension.tracking.MediaRef.parse(st.metaId, null, st.type, st.title, st.year, st.imdbId);
                app.tubestream.extension.tracking.TrackerSyncManager.pushRatingAsync(ref, 0);
                refreshDetailsActionRow(st);
                Toast.makeText(this, "Rating removed.", Toast.LENGTH_SHORT).show();
            })
            .setNegativeButton("Cancel", null)
            .create();

        for (int rowIdx = 0; rowIdx < 2; rowIdx++) {
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setPadding(0, dp(4), 0, dp(4));
            for (int col = 1; col <= 5; col++) {
                final int score = rowIdx * 5 + col;
                boolean selected = score == current;
                TextView btn = label(String.valueOf(score), 14, true, selected ? onAccentColor : textPrimary);
                btn.setGravity(Gravity.CENTER);
                btn.setFontFeatureSettings("tnum");
                btn.setBackground(pressable(roundedBg(selected ? accentColor : surfaceColor, 10, 0, 0)));
                btn.setOnClickListener(v -> {
                    libraryStore.setUserRating(st.metaId, st.type, st.title, st.year, score);
                    app.tubestream.extension.tracking.MediaRef ref =
                        app.tubestream.extension.tracking.MediaRef.parse(st.metaId, null, st.type, st.title, st.year, st.imdbId);
                    app.tubestream.extension.tracking.TrackerSyncManager.pushRatingAsync(ref, score);
                    refreshDetailsActionRow(st);
                    Toast.makeText(this, "Rated " + score + "/10", Toast.LENGTH_SHORT).show();
                    dialog.dismiss();
                });
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(44), 1f);
                if (col > 1) lp.leftMargin = dp(6);
                row.addView(btn, lp);
            }
            box.addView(row);
        }
        dialog.show();
    }

    /** Closes the pulled-down card and brings the sources to the top. */
    private void scrollToSources(DetailsPageState st) {
        if (st.sheet != null) st.sheet.close();
        final ScrollView body = st.sheetBody;
        final View section = st.sourcesSection;
        if (body != null && section != null) {
            body.post(() -> body.smoothScrollTo(0, section.getTop()));
        }
    }

    /** The first source the list would show, or null. */
    private StremioClient.StreamCandidate bestSource(DetailsPageState st) {
        for (StremioClient.StreamCandidate sc : st.streams) {
            if (!"All".equals(st.activeStreamFilter) && !st.activeStreamFilter.equals(sc.addonName)) continue;
            if (streamFilter.accepts(sc)) return sc;
        }
        return null;
    }

    private void playBestSource(DetailsPageState st) {
        StremioClient.StreamCandidate best = bestSource(st);
        if (best != null) {
            launchStreamPlayer(st, best);
            return;
        }
        // Nothing playable: show the sources list, which explains why
        scrollToSources(st);
    }

    private void updatePlayButton(DetailsPageState st) {
        if (st.playBtn == null) return;
        String episode = "";
        if ("series".equals(st.type) && st.selectedEpisodeLabel != null) {
            int sep = st.selectedEpisodeLabel.indexOf(" · ");
            episode = " " + (sep > 0 ? st.selectedEpisodeLabel.substring(0, sep) : st.selectedEpisodeLabel);
        }
        boolean ready = bestSource(st) != null;
        String text;
        if (ready) {
            String vid = st.selectedVideoId != null ? st.selectedVideoId : st.metaId;
            text = libraryStore.getPositionMs(vid) > 5000L ? "Resume" : "Play";
        } else if (st.streamsLoading || ("series".equals(st.type) && st.metaLoading)) {
            text = "Finding…";
        } else if (!st.streams.isEmpty()) {
            text = "Filtered";
        } else {
            text = "No source";
        }
        ((TextView) st.playBtn.getChildAt(1)).setText(text);
        st.playBtn.setContentDescription(text + episode);
        st.playBtn.setAlpha(ready ? 1f : 0.65f);
    }

    private void setDetailsTitle(DetailsPageState st) {
        if (st.titleTv == null) return;
        String title = st.title.isEmpty() ? "Untitled" : st.title;
        st.titleTv.setTag("title_font");
        st.titleTv.setText(title);
        st.titleTv.setTextSize(title.length() <= 8 ? 54f : (title.length() <= 16 ? 42f : 32f));
        if ("embedded".equals(libraryStore.getFontStyle()) && resolveEmbeddedBaseTypeface() != null) {
            st.titleTv.setTypeface(resolveTypeface(true, true));
        } else {
            st.titleTv.setTypeface(Typeface.create(Typeface.SERIF, Typeface.BOLD));
        }
    }

    /** Year and runtime, plus the best picture formats found among the sources. */
    private void fillDetailsMeta(DetailsPageState st) {
        if (st.metaRow == null) return;
        st.metaRow.removeAllViews();
        boolean uhd = false;
        boolean hdr = false;
        for (StremioClient.StreamCandidate sc : st.streams) {
            for (StreamFilter.Badge b : StreamFilter.badgesOf(sc)) {
                String name = b.label.toUpperCase(java.util.Locale.US);
                if (name.equals("4K") || name.equals("2160P")) uhd = true;
                if (name.startsWith("HDR")) hdr = true;
            }
        }
        for (String part : new String[]{st.year, st.runtime}) {
            if (part.isEmpty()) continue;
            TextView tv = label(part, 13, false, withAlpha(textPrimary, 191));
            tv.setPadding(0, 0, dp(14), 0);
            st.metaRow.addView(tv);
        }
        for (String badge : new String[]{uhd ? "4K" : "", hdr ? "HDR" : ""}) {
            if (badge.isEmpty()) continue;
            TextView tv = label(badge, 10, true, accentColor);
            tv.setPadding(dp(6), dp(1), dp(6), dp(1));
            tv.setBackground(roundedBg(Color.TRANSPARENT, 5, withAlpha(accentColor, 128), 1));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.rightMargin = dp(10);
            st.metaRow.addView(tv, lp);
        }
    }

    private void fillDetailsRating(DetailsPageState st) {
        if (st.rateRow == null) return;
        st.rateRow.removeAllViews();
        String value = st.rating.replace("IMDb", "").trim();
        st.rateRow.setVisibility(value.isEmpty() ? View.GONE : View.VISIBLE);
        if (value.isEmpty()) return;
        TextView badge = label("IMDb", 11, true, onAccentColor);
        badge.setPadding(dp(7), dp(1), dp(7), dp(1));
        badge.setBackground(roundedBg(accentColor, 5, 0, 0));
        st.rateRow.addView(badge);
        TextView score = label(value, 16, true, textPrimary);
        score.setPadding(dp(10), 0, 0, 0);
        st.rateRow.addView(score);
    }

    private void populateDetailsGenres(DetailsPageState st) {
        if (st.genreTv == null) return;
        st.genreTv.setText(TextUtils.join(", ", st.genres));
        st.genreTv.setVisibility(st.genres.isEmpty() ? View.GONE : View.VISIBLE);
    }

    private void refreshDetailsActionRow(DetailsPageState st) {
        if (st == null || activeDetails != st) return;
        setActionTiles(st);
        if ("series".equals(st.type) && !st.sortedEpisodes.isEmpty()) {
            renderDetailsEpisodes(st);
        }
    }


    /**
     * Addons that were unreachable at startup have no resources listed, so they would never be
     * asked for sources. Fetch their manifests again. Call from a background thread.
     */
    private List<LoadedAddon> addonsForLookup() {
        List<LoadedAddon> out = new ArrayList<>(addons);
        // Addons still loading at this moment must not be left out
        Set<String> known = new HashSet<>();
        for (LoadedAddon addon : out) known.add(addon.manifestUrl);
        for (String url : addonStore.getManifestUrls()) {
            if (known.contains(url) || !addonStore.isEnabled(url)) continue;
            JSONObject manifest = client.fetchManifest(url).data;
            if (manifest != null) out.add(new LoadedAddon(url, manifest));
        }
        List<LoadedAddon> offline = new ArrayList<>();
        List<Future<StremioClient.Result<JSONObject>>> pending = new ArrayList<>();
        for (LoadedAddon old : out) {
            if (!OFFLINE_ADDON_NAME.equals(old.name) || !addonStore.isEnabled(old.manifestUrl)) continue;
            try {
                pending.add(manifestPool.submit(() -> client.fetchManifest(old.manifestUrl)));
                offline.add(old);
            } catch (Throwable ignored) {}
        }
        for (int i = 0; i < offline.size(); i++) {
            LoadedAddon old = offline.get(i);
            JSONObject manifest = null;
            try {
                manifest = pending.get(i).get().data;
            } catch (Throwable ignored) {}
            if (manifest == null) continue;
            LoadedAddon fresh = new LoadedAddon(old.manifestUrl, manifest);
            out.set(out.indexOf(old), fresh);
            main.post(() -> {
                int at = addons.indexOf(old);
                if (at >= 0) addons.set(at, fresh);
            });
        }
        return out;
    }

    private void startDetailsMetaLoad(DetailsPageState st, int gen) {
        st.metaLoading = true;
        safeTapExec(() -> {
            List<LoadedAddon> metaAddons = new ArrayList<>();
            for (LoadedAddon addon : addonsForLookup()) {
                if (!addonStore.isEnabled(addon.manifestUrl)) continue;
                if (!StremioClient.supportsResource(addon.manifest, "meta", st.type, st.metaId)) continue;
                metaAddons.add(addon);
            }
            if (metaAddons.isEmpty()) {
                main.post(() -> {
                    if (gen != detailsGeneration || activeDetails != st || isFinishing() || isDestroyed()) return;
                    st.metaLoading = false;
                    if (st.descTv != null && st.description.isEmpty()) st.descTv.setText("No description available.");
                    if ("series".equals(st.type) && st.selectedVideoId == null) {
                        st.selectedVideoId = st.metaId;
                        st.selectedEpisodeLabel = null;
                        st.selectedNextVideoId = null;
                        startDetailsStreamLoad(st, gen);
                    }
                    if ("series".equals(st.type)) renderDetailsEpisodes(st);
                    if (!st.streamsLoading) finishPullToRefresh();
                });
                return;
            }

            List<Future<StremioClient.Result<JSONObject>>> futures = new ArrayList<>();
            CompletionService<StremioClient.Result<JSONObject>> ecs =
                new ExecutorCompletionService<>(tapFanoutPool);
            try {
                for (LoadedAddon addon : metaAddons) {
                    Future<StremioClient.Result<JSONObject>> f =
                        ecs.submit(() -> client.fetchMeta(addon.manifestUrl, st.type, st.metaId));
                    futures.add(f);
                    synchronized (activeDetailsFutures) {
                        activeDetailsFutures.add(f);
                    }
                }
            } catch (Throwable ignored) {
                return;
            }

            // Episode ids differ between addons, so prefer the first addon in the user's order
            long soft = System.currentTimeMillis() + 2500L;
            long hard = System.currentTimeMillis() + 22000L;
            boolean wantVideos = "series".equals(st.type);
            JSONObject[] answers = new JSONObject[futures.size()];
            boolean[] finished = new boolean[futures.size()];
            int finishedCount = 0;
            JSONObject meta = null;
            while (gen == detailsGeneration) {
                JSONObject best = null;
                boolean waitingOnEarlier = false;
                for (int i = 0; i < answers.length && best == null; i++) {
                    if (!finished[i]) waitingOnEarlier = true;
                    else if (answers[i] != null && (!wantVideos || hasVideos(answers[i]))) best = answers[i];
                }
                long now = System.currentTimeMillis();
                if (best != null && (!waitingOnEarlier || now >= soft)) { meta = best; break; }
                long rem = (best != null ? soft : hard) - now;
                if (finishedCount >= answers.length || rem <= 0L) { meta = best; break; }
                try {
                    Future<StremioClient.Result<JSONObject>> done = ecs.poll(Math.min(250L, rem), TimeUnit.MILLISECONDS);
                    if (done == null) continue;
                    int idx = futures.indexOf(done);
                    finished[idx] = true;
                    finishedCount++;
                    StremioClient.Result<JSONObject> res = done.get();
                    if (res != null && res.data != null) answers[idx] = res.data.optJSONObject("meta");
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                    break;
                } catch (Throwable ignored) {}
            }
            for (int i = 0; i < answers.length && meta == null; i++) meta = answers[i];
            for (Future<?> f : futures) {
                try { f.cancel(true); } catch (Throwable ignored) {}
            }
            synchronized (activeDetailsFutures) {
                activeDetailsFutures.removeAll(futures);
            }

            final JSONObject finalMeta = meta;
            main.post(() -> {
                if (gen != detailsGeneration || activeDetails != st || isFinishing() || isDestroyed()) return;
                st.metaLoading = false;
                if (finalMeta != null) {
                    String metaImdbId = finalMeta.optString("imdb_id", finalMeta.optString("imdbId", ""));
                    if (!metaImdbId.isEmpty()) st.imdbId = metaImdbId;
                    String newTitle = finalMeta.optString("name", "");
                    if (!newTitle.isEmpty()) st.title = newTitle;
                    String newPoster = finalMeta.optString("poster", "");
                    if (!newPoster.isEmpty()) st.poster = newPoster;
                    String newBg = finalMeta.optString("background", "");
                    boolean heroChanged = false;
                    if (!newBg.isEmpty() && !newBg.equals(st.background)) {
                        st.background = newBg;
                        heroChanged = true;
                    } else if (st.background.isEmpty() && !newPoster.isEmpty() && st.backdropIv != null) {
                        heroChanged = true;
                    }
                    String newYear = finalMeta.optString("releaseInfo", "");
                    if (!newYear.isEmpty()) st.year = newYear;
                    String newRating = finalMeta.optString("imdbRating", "");
                    if (!newRating.isEmpty()) st.rating = "IMDb " + newRating;
                    String newRuntime = finalMeta.optString("runtime", "");
                    if (!newRuntime.isEmpty()) st.runtime = newRuntime;
                    String newDesc = finalMeta.optString("description", "");
                    if (!newDesc.isEmpty()) st.description = newDesc;

                    JSONArray gArr = finalMeta.optJSONArray("genres");
                    if (gArr != null && gArr.length() > 0) {
                        st.genres.clear();
                        for (int i = 0; i < Math.min(4, gArr.length()); i++) {
                            String g = gArr.optString(i, "").trim();
                            if (!g.isEmpty()) st.genres.add(g);
                        }
                    }

                    setDetailsTitle(st);
                    fillDetailsMeta(st);
                    fillDetailsRating(st);
                    if (st.descTv != null) {
                        st.descTv.setText(!st.description.isEmpty() ? st.description : "No description available.");
                    }
                    populateDetailsGenres(st);
                    if (heroChanged && st.backdropIv != null) {
                        String heroUrl = !st.background.isEmpty() ? st.background : st.poster;
                        if (!heroUrl.isEmpty()) {
                            int screenW = getResources().getDisplayMetrics().widthPixels;
                            PosterLoader.load(st.backdropIv, heroUrl, Math.min(screenW, 720), 0);
                        }
                    }

                    if ("series".equals(st.type)) {
                        JSONArray videos = finalMeta.optJSONArray("videos");
                        if (videos != null && videos.length() > 0) {
                            populateDetailsEpisodesData(st, videos);
                            renderDetailsEpisodes(st);
                            if (st.selectedVideoId != null) {
                                startDetailsStreamLoad(st, gen);
                            }
                            return;
                        }
                    }
                } else if (st.descTv != null && st.description.isEmpty()) {
                    st.descTv.setText("No description available.");
                }

                if ("series".equals(st.type)) {
                    if (st.selectedVideoId == null && finalMeta == null) {
                        st.streamErrors.clear();
                        st.streamErrors.add("Couldn't load the episode list. Tap Retry sources.");
                        renderDetailsSources(st);
                    } else if (st.selectedVideoId == null) {
                        st.selectedVideoId = st.metaId;
                        st.selectedEpisodeLabel = null;
                        st.selectedNextVideoId = null;
                        startDetailsStreamLoad(st, gen);
                    }
                    renderDetailsEpisodes(st);
                }
                if (!st.streamsLoading) finishPullToRefresh();
            });
        });
    }

    private static boolean hasVideos(JSONObject meta) {
        JSONArray videos = meta.optJSONArray("videos");
        return videos != null && videos.length() > 0;
    }

    private void populateDetailsEpisodesData(DetailsPageState st, JSONArray videos) {
        st.sortedEpisodes.clear();
        Set<Integer> seasonsSet = new HashSet<>();
        for (int i = 0; i < videos.length(); i++) {
            JSONObject o = videos.optJSONObject(i);
            if (o != null) {
                try {
                    if (!o.has("episode") && o.has("number")) o.put("episode", o.optInt("number"));
                    if (o.optString("id", "").isEmpty() && o.has("episode")) {
                        o.put("id", st.metaId + ":" + o.optInt("season", 1) + ":" + o.optInt("episode"));
                    }
                } catch (org.json.JSONException ignored) {}
                st.sortedEpisodes.add(o);
                seasonsSet.add(o.optInt("season", 1));
            }
        }
        st.sortedEpisodes.sort((a, b) -> {
            int sa = a.optInt("season", 1);
            int sb = b.optInt("season", 1);
            if (sa != sb) return Integer.compare(sa, sb);
            return Integer.compare(a.optInt("episode", 0), b.optInt("episode", 0));
        });
        st.seasons.clear();
        st.seasons.addAll(seasonsSet);
        Collections.sort(st.seasons);

        episodeIds = new String[st.sortedEpisodes.size()];
        episodeLabels = new String[st.sortedEpisodes.size()];
        int resumedIdx = -1;
        long resumedAt = 0L;
        int firstUnwatchedIdx = -1;
        String today = new java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).format(new java.util.Date());
        episodeUnaired = new boolean[st.sortedEpisodes.size()];
        int firstRegularIdx = -1;
        int firstRegularUnwatchedIdx = -1;
        for (int i = 0; i < st.sortedEpisodes.size(); i++) {
            JSONObject ep = st.sortedEpisodes.get(i);
            int sNum = ep.optInt("season", 1);
            int eNum = ep.optInt("episode", i + 1);
            String eid = ep.optString("id", "");
            episodeIds[i] = eid;
            String released = ep.optString("released", "");
            episodeUnaired[i] = released.length() >= 10 && released.substring(0, 10).compareTo(today) > 0;
            episodeLabels[i] = "S" + sNum + "E" + eNum + " · " + ep.optString("title", "Episode " + eNum);
            if (sNum > 0 && firstRegularIdx < 0) firstRegularIdx = i;
            if (!eid.isEmpty()) {
                boolean watched = libraryStore.isWatched(eid);
                long at = libraryStore.getProgressUpdatedAt(eid);
                if (!watched && at > resumedAt) {
                    resumedIdx = i;
                    resumedAt = at;
                }
                if (!watched && firstUnwatchedIdx < 0) firstUnwatchedIdx = i;
                if (sNum > 0 && !watched && firstRegularUnwatchedIdx < 0) firstRegularUnwatchedIdx = i;
            }
        }

        if (!st.sortedEpisodes.isEmpty()) {
            // Prefer regular seasons (> 0) over Season 0 (Specials) for default selection
            int pickIdx = resumedIdx >= 0 ? resumedIdx
                : (firstRegularUnwatchedIdx >= 0 ? firstRegularUnwatchedIdx
                : (firstRegularIdx >= 0 ? firstRegularIdx
                : (firstUnwatchedIdx >= 0 ? firstUnwatchedIdx : 0)));
            for (int i = 0; st.preferredVideoId != null && i < st.sortedEpisodes.size(); i++) {
                if (st.preferredVideoId.equals(st.sortedEpisodes.get(i).optString("id", ""))) pickIdx = i;
            }
            JSONObject ep = st.sortedEpisodes.get(pickIdx);
            st.selectedSeason = ep.optInt("season", st.seasons.isEmpty() ? 1 : st.seasons.get(0));
            st.selectedVideoId = ep.optString("id", st.metaId);
            int eNum = ep.optInt("episode", pickIdx + 1);
            st.selectedEpisodeLabel = "S" + st.selectedSeason + "E" + eNum + " · " + ep.optString("title", "Episode " + eNum);
            st.selectedNextVideoId = (pickIdx + 1 < st.sortedEpisodes.size())
                ? st.sortedEpisodes.get(pickIdx + 1).optString("id", null) : null;
        }
    }

    private void startDetailsStreamLoad(DetailsPageState st, int gen) {
        final String videoId = st.selectedVideoId;
        if (videoId == null || videoId.isEmpty()) return;

        cancelDetailsStreamRequests(st);
        final int streamGen = st.streamRequestGen;
        st.streamsLoading = true;
        st.skippedNonHttp = 0;
        st.skippedTorrents = 0;
        st.skippedExternal = 0;
        st.streamAddonsTotal = 0;
        st.streamAddonsDone = 0;
        st.activeStreamFilter = "All";
        st.streams.clear();
        st.streamErrors.clear();
        st.addonReport.clear();
        st.externals.clear();
        renderDetailsSources(st);

        safeStreamExec(() -> {
            List<LoadedAddon> streamAddons = new ArrayList<>();
            final String imdbVideo = StremioClient.imdbVideoId(st.imdbId, st.type, videoId, st.selectedEpisodeLabel);
            for (LoadedAddon addon : addonsForLookup()) {
                if (!addonStore.isEnabled(addon.manifestUrl)) continue;
                if (!StremioClient.supportsResource(addon.manifest, "stream", st.type, videoId)
                        && (imdbVideo == null
                        || !StremioClient.supportsResource(addon.manifest, "stream", st.type, imdbVideo))) continue;
                streamAddons.add(addon);
            }
            if (streamAddons.isEmpty()) {
                main.post(() -> {
                    if (gen != detailsGeneration || streamGen != st.streamRequestGen || activeDetails != st) return;
                    st.streamsLoading = false;
                    renderDetailsSources(st);
                });
                return;
            }

            final int totalSources = streamAddons.size();
            main.post(() -> {
                if (gen != detailsGeneration || streamGen != st.streamRequestGen || activeDetails != st) return;
                st.streamAddonsTotal = totalSources;
                for (LoadedAddon addon : streamAddons) st.addonReport.put(addon.name, "waiting…");
                renderDetailsSources(st);
            });

            CompletionService<AddonStreamResult> ecs =
                new ExecutorCompletionService<>(streamFanoutPool);
            List<Future<AddonStreamResult>> futures = new ArrayList<>();
            try {
                for (LoadedAddon addon : streamAddons) {
                    final String aName = addon.name;
                    final String aUrl = addon.manifestUrl;
                    final boolean takesImdb = imdbVideo != null
                        && StremioClient.supportsResource(addon.manifest, "stream", st.type, imdbVideo);
                    final String askId = StremioClient.supportsResource(addon.manifest, "stream", st.type, videoId)
                        ? videoId : imdbVideo;
                    Future<AddonStreamResult> f = ecs.submit(() -> {
                        StremioClient.Result<StremioClient.StreamBatch> res =
                            client.fetchHttpStreamsWithRetry(aUrl, aName, st.type, askId);
                        if (takesImdb && !imdbVideo.equals(askId) && res != null && res.data != null
                                && res.data.httpStreams.isEmpty() && streamGen == st.streamRequestGen) {
                            StremioClient.Result<StremioClient.StreamBatch> again =
                                client.fetchHttpStreams(aUrl, aName, st.type, imdbVideo);
                            if (again.data != null && !again.data.httpStreams.isEmpty()) res = again;
                        }
                        return new AddonStreamResult(aName, res);
                    });
                    futures.add(f);
                    synchronized (st.activeStreamFutures) {
                        st.activeStreamFutures.add(f);
                    }
                }
            } catch (Throwable ignored) {
                main.post(() -> {
                    if (gen != detailsGeneration || streamGen != st.streamRequestGen || activeDetails != st) return;
                    st.streamsLoading = false;
                    renderDetailsSources(st);
                });
                return;
            }

            List<StremioClient.StreamCandidate> collected = new ArrayList<>();
            Set<String> seenUrls = new HashSet<>();
            List<String> errs = new ArrayList<>();
            int skippedTotal = 0;
            int skippedTorrentsTotal = 0;
            int skippedExternalTotal = 0;
            int doneCount = 0;
            boolean hitDeadline = false;
            long deadline = System.currentTimeMillis() + 75000L;

            while (doneCount < futures.size()) {
                if (gen != detailsGeneration || streamGen != st.streamRequestGen) break;
                long rem = deadline - System.currentTimeMillis();
                if (rem <= 0L) {
                    hitDeadline = true;
                    break;
                }
                try {
                    Future<AddonStreamResult> done = ecs.poll(Math.min(250L, Math.max(80L, rem)), TimeUnit.MILLISECONDS);
                    if (done == null) {
                        continue;
                    }
                    doneCount++;
                    AddonStreamResult wrapped = done.get();
                    String addonName = wrapped != null ? wrapped.addonName : "Addon";
                    StremioClient.Result<StremioClient.StreamBatch> res = wrapped != null ? wrapped.result : null;
                    if (res != null) {
                        final String outcome = res.error != null ? res.error
                            : res.data == null || (res.data.httpStreams.isEmpty() && res.data.externalStreams.isEmpty())
                                ? "no direct streams"
                            : res.data.externalStreams.isEmpty() ? String.valueOf(res.data.httpStreams.size())
                            : res.data.httpStreams.size() + " + " + res.data.externalStreams.size() + " web";
                        main.post(() -> {
                            if (gen != detailsGeneration || streamGen != st.streamRequestGen) return;
                            st.addonReport.put(addonName, outcome);
                        });
                    }
                    if (res != null && res.error != null) {
                        errs.add(addonName + ": " + res.error);
                    } else if (res != null && res.data != null) {
                        final List<StremioClient.StreamCandidate> web = res.data.externalStreams;
                        if (!web.isEmpty()) main.post(() -> {
                            if (gen != detailsGeneration || streamGen != st.streamRequestGen) return;
                            st.externals.addAll(web);
                        });
                        skippedTotal += res.data.skippedNonHttp;
                        skippedTorrentsTotal += res.data.skippedTorrents;
                        skippedExternalTotal += res.data.skippedExternal;
                        for (StremioClient.StreamCandidate sc : res.data.httpStreams) {
                            // Merge only true repeats: same addon, link, headers, name and size
                            if (sc != null && sc.url != null && seenUrls.add(sc.addonName + '\n' + sc.url + '\n'
                                    + sc.proxyHeadersJson + '\n' + sc.title + '\n' + sc.sizeBytes)) {
                                collected.add(sc);
                            }
                        }
                    }
                } catch (Throwable ignored) {
                    doneCount++;
                }

                // Sort snapshot and push live update as soon as each addon finishes
                List<StremioClient.StreamCandidate> snapshot = new ArrayList<>(collected);
                sortStreamCandidates(snapshot);
                final int fDone = doneCount;
                final int fSkipped = skippedTotal;
                final int fSkippedTorrents = skippedTorrentsTotal;
                final int fSkippedExternal = skippedExternalTotal;
                final List<String> fErrs = new ArrayList<>(errs);
                main.post(() -> {
                    if (gen != detailsGeneration || streamGen != st.streamRequestGen || activeDetails != st) return;
                    st.streams.clear();
                    st.streams.addAll(snapshot);
                    st.streamErrors.clear();
                    st.streamErrors.addAll(fErrs);
                    st.skippedNonHttp = fSkipped;
                    st.skippedTorrents = fSkippedTorrents;
                    st.skippedExternal = fSkippedExternal;
                    st.streamAddonsDone = fDone;
                    renderDetailsSources(st);
                });
            }

            if (hitDeadline && collected.isEmpty() && errs.isEmpty()) {
                errs.add("Addons took too long to respond on first load. Tap Retry sources.");
            }

            for (Future<?> f : futures) {
                try { f.cancel(true); } catch (Throwable ignored) {}
            }
            synchronized (st.activeStreamFutures) {
                st.activeStreamFutures.removeAll(futures);
            }

            final List<String> finalErrs = new ArrayList<>(errs);
            main.post(() -> {
                if (gen != detailsGeneration || streamGen != st.streamRequestGen || activeDetails != st) return;
                st.streamErrors.clear();
                st.streamErrors.addAll(finalErrs);
                for (java.util.Map.Entry<String, String> e : st.addonReport.entrySet()) {
                    if ("waiting…".equals(e.getValue())) e.setValue("no reply in time");
                }
                st.streamsLoading = false;
                renderDetailsSources(st);
                finishPullToRefresh();
            });
        });
    }

    private boolean isTransientStreamError(String err) {
        if (err == null) return false;
        String lower = err.toLowerCase(java.util.Locale.US);
        return lower.contains("unreachable") || lower.contains("http 5"); // a timeout has already waited long enough
    }

    private void sortStreamCandidates(List<StremioClient.StreamCandidate> list) {
        String sortMode = libraryStore.getStreamSort();
        if ("size".equals(sortMode)) {
            list.sort((a, b) -> Long.compare(
                a.sizeBytes <= 0 ? Long.MAX_VALUE : a.sizeBytes,
                b.sizeBytes <= 0 ? Long.MAX_VALUE : b.sizeBytes
            ));
        } else if ("priority".equals(sortMode)) {
            list.sort((a, b) -> a.priority != b.priority ? Integer.compare(a.priority, b.priority)
                : Integer.compare(qualityRank(b.quality), qualityRank(a.quality)));
        } else if ("addon".equals(sortMode)) {
            list.sort(Comparator.comparing(s -> s.addonName.toLowerCase()));
        } else {
            list.sort((a, b) -> Integer.compare(qualityRank(b.quality), qualityRank(a.quality)));
        }
        // HTTP-first invariant: direct HTTP/Debrid & Telegram links always rank ahead of P2P torrents.
        list.sort((a, b) -> Boolean.compare(StreamFilter.isTorrentStream(a), StreamFilter.isTorrentStream(b)));
    }

    private void showStreamFilterDialog(DetailsPageState st) {
        LinearLayout panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setPadding(dp(20), dp(8), dp(20), dp(8));

        // Options come from this title's sources, plus anything already chosen
        java.util.Map<String, Integer> qualityCounts = new java.util.HashMap<>();
        java.util.Map<String, Integer> languageCounts = new java.util.TreeMap<>();
        for (StremioClient.StreamCandidate sc : st.streams) {
            qualityCounts.merge(StreamFilter.qualityOf(sc), 1, Integer::sum);
            for (String code : StreamFilter.languagesOf(sc)) languageCounts.merge(code, 1, Integer::sum);
        }
        for (String code : streamFilter.languages) languageCounts.putIfAbsent(code, 0);

        final java.util.Map<String, CheckBox> qualityBoxes = new java.util.LinkedHashMap<>();
        panel.addView(sectionHeader("Quality (none ticked = all)"));
        for (String key : new String[]{"4k", "1080p", "720p", "480p", StreamFilter.UNKNOWN}) {
            if (!qualityCounts.containsKey(key) && !streamFilter.qualities.contains(key)) continue;
            String name = StreamFilter.UNKNOWN.equals(key) ? "Unknown" : "4k".equals(key) ? "4K" : key;
            CheckBox box = filterBox(name + " (" + qualityCounts.getOrDefault(key, 0) + ")",
                streamFilter.qualities.contains(key));
            qualityBoxes.put(key, box);
            panel.addView(box);
        }

        final java.util.Map<String, CheckBox> languageBoxes = new java.util.LinkedHashMap<>();
        panel.addView(sectionHeader("Audio language (none ticked = all)"));
        for (java.util.Map.Entry<String, Integer> entry : languageCounts.entrySet()) {
            String code = entry.getKey();
            String name = StreamFilter.UNKNOWN.equals(code) ? "Not stated" : languageLabel(code);
            CheckBox box = filterBox(name + " (" + entry.getValue() + ")", streamFilter.languages.contains(code));
            languageBoxes.put(code, box);
            panel.addView(box);
        }

        panel.addView(sectionHeader("Largest file size"));
        final int[] sizes = {0, 1, 2, 4, 8, 15};
        final android.widget.RadioGroup sizeGroup = new android.widget.RadioGroup(this);
        for (int i = 0; i < sizes.length; i++) {
            android.widget.RadioButton option = new android.widget.RadioButton(this);
            option.setId(i + 1);
            option.setText(sizes[i] == 0 ? "Any size" : "Up to " + sizes[i] + " GB");
            option.setTextColor(textPrimary);
            sizeGroup.addView(option);
            if (sizes[i] == streamFilter.maxSizeGb) sizeGroup.check(i + 1);
        }
        panel.addView(sizeGroup);

        panel.addView(sectionHeader("Format"));
        final CheckBox cam = filterBox("Hide CAM copies", streamFilter.hideCam);
        final CheckBox hdr = filterBox("Hide HDR and Dolby Vision", streamFilter.hideHdr);
        final CheckBox hevc = filterBox("Hide HEVC (x265)", streamFilter.hideHevc);
        final CheckBox av1 = filterBox("Hide AV1", streamFilter.hideAv1);
        panel.addView(cam);
        panel.addView(hdr);
        panel.addView(hevc);
        panel.addView(av1);

        ScrollView scroll = new ScrollView(this);
        scroll.addView(panel);
        new AlertDialog.Builder(this)
            .setTitle("Filter sources")
            .setView(scroll)
            .setPositiveButton("Apply", (d, w) -> {
                applyFilterBoxes(qualityBoxes, streamFilter.qualities);
                applyFilterBoxes(languageBoxes, streamFilter.languages);
                int checked = sizeGroup.getCheckedRadioButtonId();
                if (checked > 0) streamFilter.maxSizeGb = sizes[checked - 1];
                streamFilter.hideCam = cam.isChecked();
                streamFilter.hideHdr = hdr.isChecked();
                streamFilter.hideHevc = hevc.isChecked();
                streamFilter.hideAv1 = av1.isChecked();
                streamFilter.save();
                renderDetailsSources(st);
            })
            .setNeutralButton("Reset", (d, w) -> {
                streamFilter.reset();
                renderDetailsSources(st);
            })
            .setNegativeButton("Cancel", null)
            .show();
    }

    private CheckBox filterBox(String text, boolean checked) {
        CheckBox box = new CheckBox(this);
        box.setText(text);
        box.setTextColor(textPrimary);
        box.setChecked(checked);
        return box;
    }

    /** Keeps earlier choices that had no box this time. */
    private static void applyFilterBoxes(java.util.Map<String, CheckBox> boxes, Set<String> chosen) {
        for (java.util.Map.Entry<String, CheckBox> entry : boxes.entrySet()) {
            if (entry.getValue().isChecked()) chosen.add(entry.getKey());
            else chosen.remove(entry.getKey());
        }
    }

    private void renderDetailsSources(DetailsPageState st) {
        if (st == null || activeDetails != st || st.sourcesListWrap == null) return;

        updatePlayButton(st);
        fillDetailsMeta(st);

        // Show selected episode label next to "Sources" for series
        if (st.sourcesEpTag != null) {
            if ("series".equals(st.type) && st.selectedEpisodeLabel != null && !st.selectedEpisodeLabel.isEmpty()) {
                String compact = st.selectedEpisodeLabel;
                int sep = compact.indexOf(" · ");
                if (sep > 0) compact = compact.substring(0, sep);
                st.sourcesEpTag.setText(compact);
                st.sourcesEpTag.setVisibility(View.VISIBLE);
            } else {
                st.sourcesEpTag.setText("");
            }
        }

        // Header status text
        if (st.sourcesStatusTv != null) {
            String status;
            if (st.streamsLoading) {
                if (st.streamAddonsTotal > 0) {
                    status = st.streams.isEmpty()
                        ? ("Searching " + st.streamAddonsDone + "/" + st.streamAddonsTotal + "…")
                        : (st.streams.size() + " found · " + st.streamAddonsDone + "/" + st.streamAddonsTotal);
                } else {
                    status = "Searching…";
                }
            } else if (!st.streams.isEmpty()) {
                String skippedNote = StremioClient.formatSkippedSummary(st.skippedTorrents, st.skippedExternal);
                status = st.streams.size() + (st.streams.size() == 1 ? " source" : " sources")
                    + (!skippedNote.isEmpty() ? " · " + skippedNote : "");
            } else if ("series".equals(st.type) && st.metaLoading) {
                status = "Loading episodes…";
            } else if (!st.externals.isEmpty()) {
                status = st.externals.size() + (st.externals.size() == 1 ? " web link" : " web links");
            } else {
                status = "0 sources";
            }
            st.sourcesStatusTv.setText(status);
        }

        // Dedicated Sort row (keeps addon filters uncluttered on narrow phones)
        if (st.sortChipScroll != null && st.sortChipRow != null) {
            st.sortChipRow.removeAllViews();
            if (!st.streams.isEmpty()) {
                st.sortChipScroll.setVisibility(View.VISIBLE);
                TextView sortLbl = label("Sort", 12, true, textSecondary);
                sortLbl.setPadding(0, 0, dp(10), 0);
                st.sortChipRow.addView(sortLbl);

                String curSort = libraryStore.getStreamSort();
                String[][] sortOpts = {
                    {"recommended", "Best"}, {"quality", "Quality"}, {"smallest", "Smallest"},
                    {"largest", "Largest"}, {"cached", "Instant"}, {"addon", "Addon"},
                    {"priority", "Priority"}
                };
                for (String[] so : sortOpts) {
                    boolean sActive = so[0].equals(curSort) || ("smallest".equals(so[0]) && "size".equals(curSort));
                    Button sb = detailsChip(so[1], sActive);
                    final String modeKey = so[0];
                    sb.setOnClickListener(v -> {
                        libraryStore.setStreamSort(modeKey);
                        renderDetailsSources(st);
                    });
                    LinearLayout.LayoutParams sLp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT, dp(36)
                    );
                    sLp.setMargins(0, 0, dp(8), 0);
                    st.sortChipRow.addView(sb, sLp);
                }
            } else {
                st.sortChipScroll.setVisibility(View.GONE);
            }
        }

        // Dedicated Filter & Addon row
        if (st.filterChipScroll != null && st.filterChipRow != null) {
            st.filterChipRow.removeAllViews();
            if (!st.streams.isEmpty()) {
                st.filterChipScroll.setVisibility(View.VISIBLE);
                int applied = streamFilter.activeCount();
                Button filterButton = detailsChip(applied > 0 ? "Filter (" + applied + ")" : "Filter", applied > 0);
                Drawable filterIcon = UiIcons.get("filter", applied > 0 ? onAccentColor : textPrimary);
                filterIcon.setBounds(0, 0, dp(16), dp(16));
                filterButton.setCompoundDrawables(filterIcon, null, null, null);
                filterButton.setCompoundDrawablePadding(dp(6));
                filterButton.setOnClickListener(v -> showStreamFilterDialog(st));
                LinearLayout.LayoutParams filterLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, dp(36));
                filterLp.setMargins(0, 0, dp(8), 0);
                st.filterChipRow.addView(filterButton, filterLp);

                List<String> filterChips = new ArrayList<>();
                filterChips.add("All");
                Set<String> seenAddons = new HashSet<>();
                for (StremioClient.StreamCandidate sc : st.streams) {
                    if (seenAddons.add(sc.addonName) && seenAddons.size() <= 4) {
                        filterChips.add(sc.addonName);
                    }
                }
                if (!filterChips.contains(st.activeStreamFilter)) st.activeStreamFilter = "All";

                for (String f : filterChips) {
                    boolean active = f.equals(st.activeStreamFilter);
                    Button cb = detailsChip(f, active);
                    cb.setOnClickListener(v -> {
                        st.activeStreamFilter = f;
                        renderDetailsSources(st);
                    });
                    LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT, dp(36)
                    );
                    lp.setMargins(0, 0, dp(8), 0);
                    st.filterChipRow.addView(cb, lp);
                }
            } else {
                st.filterChipScroll.setVisibility(View.GONE);
            }
        }

        // Source cards list
        st.sourcesListWrap.removeAllViews();
        if (st.streams.isEmpty() && st.externals.isEmpty()) {
            LinearLayout emptyBox = new LinearLayout(this);
            emptyBox.setOrientation(LinearLayout.VERTICAL);
            emptyBox.setBackground(roundedBg(materialMode ? bgColor : surfaceColor, 16, dividerColor, 1));
            emptyBox.setPadding(dp(14), dp(14), dp(14), dp(14));

            if (st.streamsLoading || ("series".equals(st.type) && st.metaLoading)) {
                emptyBox.addView(label("Finding playable sources…", 13, true, textPrimary));
                String progressMsg = "Querying your enabled addons for direct HTTP streams.";
                if (!st.addonReport.isEmpty()) {
                    StringBuilder liveReport = new StringBuilder();
                    for (java.util.Map.Entry<String, String> e : st.addonReport.entrySet()) {
                        if (liveReport.length() > 0) liveReport.append('\n');
                        liveReport.append(e.getKey()).append(": ").append(e.getValue());
                    }
                    progressMsg = liveReport.toString();
                }
                TextView sub = label(progressMsg, 11, false, textSecondary);
                sub.setPadding(0, dp(3), 0, 0);
                emptyBox.addView(sub);
                View bones = skeleton(3, 0, 62, false);
                bones.setPadding(0, dp(12), 0, 0);
                emptyBox.addView(bones);
            } else {
                emptyBox.addView(label("No direct HTTP streams returned", 13, true, textPrimary));
                String skippedNote = StremioClient.formatSkippedSummary(st.skippedTorrents, st.skippedExternal);
                String msg = !skippedNote.isEmpty()
                    ? ("Skipped non-direct entries (" + skippedNote + "). Only direct HTTP/debrid streams are playable.")
                    : "Try refreshing or enable another stream addon in Settings.";
                if (!st.streamErrors.isEmpty()) {
                    msg += "\n" + TextUtils.join("\n", st.streamErrors);
                }
                TextView sub = label(msg, 11, false, textSecondary);
                sub.setPadding(0, dp(4), 0, dp(10));
                emptyBox.addView(sub);

                Button retry = outlineButton("Retry sources");
                retry.setOnClickListener(v -> {
                    StremioClient.clearStreamCache();
                    if ("series".equals(st.type) && st.selectedVideoId == null) {
                        startDetailsMetaLoad(st, detailsGeneration);
                    } else {
                        startDetailsStreamLoad(st, detailsGeneration);
                    }
                });
                emptyBox.addView(retry, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(34)));
            }
            LinearLayout.LayoutParams eLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            );
            eLp.setMargins(0, 0, 0, dp(10));
            st.sourcesListWrap.addView(emptyBox, eLp);
            return;
        }

        int shown = 0;
        int hidden = 0;
        String activeSort = libraryStore.getStreamSort();
        List<StremioClient.StreamCandidate> filtered = new ArrayList<>();
        for (StremioClient.StreamCandidate sc : st.streams) {
            String flt = st.activeStreamFilter;
            if (!"All".equals(flt) && !flt.equals(sc.addonName)) continue;
            if (!streamFilter.accepts(sc)) {
                hidden++;
                continue;
            }
            shown++;
            filtered.add(sc);
        }
        if ("addon".equals(activeSort) || "priority".equals(activeSort)) {
            if ("priority".equals(activeSort)) filtered = StreamFilter.sort(filtered, activeSort);
            java.util.Map<String, List<StremioClient.StreamCandidate>> groups = new java.util.LinkedHashMap<>();
            for (StremioClient.StreamCandidate sc : filtered) {
                groups.computeIfAbsent(sc.addonName, k -> new ArrayList<>()).add(sc);
            }
            for (java.util.Map.Entry<String, List<StremioClient.StreamCandidate>> group : groups.entrySet()) {
                if (groups.size() > 1) {
                    TextView header = label(group.getKey() + " · " + group.getValue().size(), 12, true, accentColor);
                    header.setPadding(dp(4), dp(10), 0, dp(6));
                    st.sourcesListWrap.addView(header);
                }
                for (StremioClient.StreamCandidate sc : group.getValue()) {
                    st.sourcesListWrap.addView(buildNuvioStreamCard(st, sc));
                }
            }
        } else {
            List<StremioClient.StreamCandidate> sorted = StreamFilter.sort(filtered, activeSort);
            for (StremioClient.StreamCandidate sc : sorted) {
                st.sourcesListWrap.addView(buildNuvioStreamCard(st, sc));
            }
        }
        for (StremioClient.StreamCandidate sc : st.externals) {
            String flt = st.activeStreamFilter;
            if (!"All".equals(flt) && !flt.equals(sc.addonName)) continue;
            shown++;
            TextView web = label("↗ " + sc.addonName + " · " + sc.title + "\nOpens in browser", 12, false, textPrimary);
            web.setPadding(dp(4), dp(11), dp(4), dp(11));
            HostUiBridge.applyBoundedRipple(web);
            web.setOnClickListener(v -> ExternalLinks.open(this, sc.url));
            st.sourcesListWrap.addView(web);
            st.sourcesListWrap.addView(divider());
        }
        if (hidden > 0) {
            TextView note = label(hidden + (hidden == 1 ? " source" : " sources") + " hidden by your filters", 11, false, textSecondary);
            note.setPadding(dp(4), dp(6), 0, dp(4));
            st.sourcesListWrap.addView(note);
            Button clear = flatButton("Reset filters", accentColor);
            clear.setOnClickListener(v -> {
                streamFilter.reset();
                renderDetailsSources(st);
            });
            st.sourcesListWrap.addView(clear, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(34)));
        }
        if (shown == 0) {
            TextView noMatch = label("No sources to show.", 12, false, textSecondary);
            noMatch.setPadding(0, dp(8), 0, dp(10));
            st.sourcesListWrap.addView(noMatch);
        } else {
            if (st.addonReport.size() > 1) {
                StringBuilder report = new StringBuilder();
                for (java.util.Map.Entry<String, String> e : st.addonReport.entrySet()) {
                    if (report.length() > 0) report.append('\n');
                    report.append(e.getKey()).append(": ").append(e.getValue());
                }
                TextView reportTv = label(report.toString(), 11, false, textSecondary);
                reportTv.setPadding(dp(4), dp(2), dp(4), dp(4));
                reportTv.setVisibility(View.GONE);
                Button status = flatButton("Show add-on status", textSecondary);
                status.setOnClickListener(v -> {
                    boolean show = reportTv.getVisibility() != View.VISIBLE;
                    reportTv.setVisibility(show ? View.VISIBLE : View.GONE);
                    status.setText(show ? "Hide add-on status" : "Show add-on status");
                });
                st.sourcesListWrap.addView(status, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, dp(36)));
                st.sourcesListWrap.addView(reportTv);
            }
            // The page has no pull to refresh, so reloading is always offered
            Button again = outlineButton("Reload sources");
            again.setOnClickListener(v -> {
                StremioClient.clearStreamCache();
                startDetailsStreamLoad(st, detailsGeneration);
            });
            LinearLayout.LayoutParams againLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(34));
            againLp.setMargins(0, dp(4), 0, dp(6));
            st.sourcesListWrap.addView(again, againLp);
        }
    }

    private View buildNuvioStreamCard(DetailsPageState st, StremioClient.StreamCandidate sc) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.HORIZONTAL);
        card.setGravity(Gravity.CENTER_VERTICAL);
        card.setPadding(dp(12), dp(14), dp(2), dp(14));
        card.setMinimumHeight(dp(64));
        card.setBackground(pressable(roundedBg(withAlpha(textPrimary, 13), 20, withAlpha(textPrimary, 23), 1)));

        String qText = (sc.quality != null && !sc.quality.isEmpty()) ? sc.quality : "Auto";
        TextView qTv = label(qText, 12, true, onAccentContainerColor);
        qTv.setFontFeatureSettings("tnum");
        qTv.setGravity(Gravity.CENTER);
        qTv.setSingleLine(true);
        qTv.setBackground(roundedBg(accentContainerColor, 10, 0, 0));
        LinearLayout.LayoutParams qLp = new LinearLayout.LayoutParams(dp(54), dp(34));
        qLp.rightMargin = dp(12);
        card.addView(qTv, qLp);

        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);
        TextView addonTv = label(sc.addonName != null ? sc.addonName : "", 13, true, textPrimary);
        addonTv.setSingleLine(true);
        addonTv.setEllipsize(TextUtils.TruncateAt.END);
        texts.addView(addonTv);

        if (sc.title != null && !sc.title.isEmpty()) {
            TextView subTv = label(sc.title, 11, false, textSecondary);
            subTv.setMaxLines(2);
            subTv.setEllipsize(TextUtils.TruncateAt.END);
            texts.addView(subTv);
        }

        java.util.List<StreamFilter.Badge> badges = StreamFilter.badgesOf(sc);
        if (!badges.isEmpty()) {
            BadgeWrapLayout badgeWrap = new BadgeWrapLayout(this, dp(4), dp(4));
            badgeWrap.setPadding(0, dp(5), 0, 0);
            int maxBadges = Math.min(badges.size(), 6);
            for (int bi = 0; bi < maxBadges; bi++) {
                StreamFilter.Badge b = badges.get(bi);
                int bBg = surface2Color;
                int bFg = textSecondary;
                if ("gold".equals(b.tone)) {
                    bBg = Color.argb(46, 245, 197, 24);
                    bFg = Color.parseColor("#F5C518");
                } else if ("cyan".equals(b.tone)) {
                    bBg = Color.argb(42, 56, 189, 248);
                    bFg = Color.parseColor("#38BDF8");
                } else if ("emerald".equals(b.tone)) {
                    bBg = Color.argb(44, 34, 197, 94);
                    bFg = Color.parseColor("#22C55E");
                } else if ("red".equals(b.tone)) {
                    bBg = Color.argb(46, 229, 9, 20);
                    bFg = Color.parseColor("#FF5B63");
                }
                TextView bt = label(b.label, 9, true, bFg);
                bt.setFontFeatureSettings("tnum");
                bt.setLetterSpacing(0.03f);
                bt.setSingleLine(true);
                bt.setPadding(dp(6), dp(2), dp(6), dp(2));
                bt.setBackground(roundedBg(bBg, 5, 0, 0));
                badgeWrap.addView(bt, new ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            }
            texts.addView(badgeWrap, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        }
        card.addView(texts, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        ImageView more = new ImageView(this);
        more.setImageDrawable(UiIcons.get("more", textSecondary));
        more.setContentDescription("Download or copy link");
        more.setPadding(dp(11), dp(11), dp(11), dp(11));
        HostUiBridge.applyHostRipple(more);
        more.setOnClickListener(v -> showStreamActionDialog(st.title, st.selectedEpisodeLabel, sc));
        card.addView(more, new LinearLayout.LayoutParams(dp(42), dp(42)));

        card.setOnClickListener(v -> launchStreamPlayer(st, sc));
        card.setOnLongClickListener(v -> {
            showStreamActionDialog(st.title, st.selectedEpisodeLabel, sc);
            return true;
        });

        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(8);
        card.setLayoutParams(lp);
        return card;
    }

    private void launchStreamPlayer(DetailsPageState st, StremioClient.StreamCandidate sc) {
        if (StreamFilter.isTorrentStream(sc)) {
            try {
                Class.forName(TORRENT_MODULE_CLASS)
                    .getMethod("showConsentIfNeeded", Activity.class, Runnable.class)
                    .invoke(null, this, (Runnable) () -> launchStreamPlayerNow(st, sc));
                return;
            } catch (Throwable ignored) {
                // Fall through if TorrentModule is absent
            }
        }
        launchStreamPlayerNow(st, sc);
    }

    private void launchStreamPlayerNow(DetailsPageState st, StremioClient.StreamCandidate sc) {
        Intent intent = new Intent(this, YouTubeStyledPlayerActivity.class);
        intent.putExtra("stream_url", sc.url);
        if (sc.proxyHeadersJson != null && !sc.proxyHeadersJson.isEmpty()) {
            intent.putExtra("proxy_headers", sc.proxyHeadersJson);
        }
        String vid = (st.selectedVideoId != null && !st.selectedVideoId.isEmpty()) ? st.selectedVideoId : st.metaId;
        intent.putExtra("meta_id", st.metaId);
        intent.putExtra("media_type", st.type);
        intent.putExtra("imdb_id", st.imdbId);
        intent.putExtra("video_id", vid);
        intent.putExtra("title", st.title);
        intent.putExtra("poster", st.poster);
        if (st.year != null && !st.year.isEmpty()) intent.putExtra("year", st.year);
        if (st.selectedEpisodeLabel != null) intent.putExtra("episode_label", st.selectedEpisodeLabel);
        if (st.selectedNextVideoId != null) intent.putExtra("next_video_id", st.selectedNextVideoId);
        if ("series".equals(st.type) && episodeIds != null) {
            intent.putExtra("episode_ids", episodeIds);
            intent.putExtra("episode_labels", episodeLabels);
            intent.putExtra("episode_unaired", episodeUnaired);
        }
        intent.putExtra("stream_addon", sc.addonName);
        intent.putExtra("stream_quality", sc.quality);
        if (!st.streams.isEmpty()) {
            try {
                List<StremioClient.StreamCandidate> ranked = StreamFilter.sort(st.streams, libraryStore.getStreamSort());
                org.json.JSONArray arr = new org.json.JSONArray();
                int approxBytes = 0;
                int limit = Math.min(ranked.size(), 24);
                for (int i = 0; i < limit; i++) {
                    StremioClient.StreamCandidate cand = ranked.get(i);
                    if (cand == null || cand.url == null || cand.url.isEmpty()) continue;
                    JSONObject o = new JSONObject();
                    o.put("addonName", cand.addonName != null ? cand.addonName : "Addon");
                    o.put("title", cand.title != null ? cand.title : "");
                    o.put("url", cand.url);
                    o.put("quality", cand.quality != null ? cand.quality : "Auto");
                    o.put("tags", cand.tags != null ? cand.tags : "");
                    o.put("sizeBytes", cand.sizeBytes);
                    o.put("headers", cand.proxyHeadersJson != null ? cand.proxyHeadersJson : "");
                    o.put("languages", cand.languages != null ? cand.languages : "");
                    o.put("priority", cand.priority);
                    String entryStr = o.toString();
                    if (approxBytes + entryStr.length() > 155_000) break;
                    approxBytes += entryStr.length();
                    arr.put(o);
                }
                if (arr.length() > 0) {
                    intent.putExtra("preloaded_streams_json", arr.toString());
                }
            } catch (Throwable ignored) {}
        }
        startActivity(intent);
    }

    private void showStreamActionDialog(String title, String episodeLabel, StremioClient.StreamCandidate sc) {
        if (sc == null || sc.url == null || sc.url.trim().isEmpty()) return;
        final boolean isTorrent = StreamFilter.isTorrentStream(sc);
        final boolean wifiOnly = libraryStore.getWifiOnlyDownloads();
        final String[] options = isTorrent
            ? new String[]{ "Copy magnet link" }
            : new String[]{
                wifiOnly ? "Download (Wi-Fi only)" : "Download (Wi-Fi + mobile)",
                "Copy stream link"
            };
        String header = (sc.quality != null && !sc.quality.isEmpty() ? sc.quality + " · " : "") + sc.addonName;
        new AlertDialog.Builder(this)
            .setTitle(header)
            .setItems(options, (d, which) -> {
                if (!isTorrent && which == 0) {
                    enqueueStreamDownload(title, episodeLabel, sc);
                } else {
                    String toCopy = sc.url;
                    if (isTorrent) {
                        try {
                            Object ref = Class.forName("app.tubestream.extension.torrent.TorrentUri")
                                .getMethod("parse", String.class)
                                .invoke(null, sc.url);
                            if (ref != null) {
                                Object magnet = ref.getClass().getMethod("toMagnetUri").invoke(ref);
                                if (magnet instanceof String && !((String) magnet).isEmpty()) toCopy = (String) magnet;
                            }
                        } catch (Throwable ignored) {}
                    }
                    try {
                        ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
                        if (cm != null) {
                            cm.setPrimaryClip(ClipData.newPlainText(isTorrent ? "Magnet link" : "Stream URL", toCopy));
                            Toast.makeText(this, isTorrent ? "Copied magnet link" : "Copied stream link", Toast.LENGTH_SHORT).show();
                        }
                    } catch (Throwable ignored) {}
                }
            })
            .setNegativeButton("Cancel", null)
            .show();
    }

    private void enqueueStreamDownload(String title, String episodeLabel, StremioClient.StreamCandidate sc) {
        String url = sc.url != null ? sc.url.trim() : "";
        if (url.startsWith("tg://stream/")) {
            try {
                Class.forName(TELEGRAM_MODULE_CLASS)
                    .getMethod("downloadStream", Context.class, String.class)
                    .invoke(null, getApplicationContext(), url);
            } catch (Throwable ignored) {
                Toast.makeText(this, "Telegram download unavailable in this build.", Toast.LENGTH_SHORT).show();
            }
            return;
        }
        if (!url.startsWith("http://") && !url.startsWith("https://")) {
            Toast.makeText(this, "Only direct HTTP/HTTPS or Telegram streams can be downloaded.", Toast.LENGTH_SHORT).show();
            return;
        }
        if (isAdaptivePlaylistUrl(url)) {
            new AlertDialog.Builder(this)
                .setTitle("HLS / DASH stream")
                .setMessage("This source is a streaming playlist (.m3u8 / .mpd) rather than a single video file. Android's built-in downloader cannot merge playlists without heavy tools like FFmpeg. Pick a direct MP4/MKV source instead, or copy the link.")
                .setPositiveButton("Copy link", (d, w) -> {
                    try {
                        ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
                        if (cm != null) {
                            cm.setPrimaryClip(ClipData.newPlainText("Stream URL", url));
                            Toast.makeText(this, "Copied stream link", Toast.LENGTH_SHORT).show();
                        }
                    } catch (Throwable ignored) {}
                })
                .setNegativeButton("Close", null)
                .show();
            return;
        }
        DownloadManager dm = (DownloadManager) getSystemService(Context.DOWNLOAD_SERVICE);
        if (dm == null) {
            Toast.makeText(this, "Download manager unavailable on this device.", Toast.LENGTH_SHORT).show();
            return;
        }
        String urlExt = detectVideoExtensionFromUrl(url);
        if (urlExt != null) {
            enqueueDownload(dm, sc, url, title, episodeLabel, urlExt);
            return;
        }
        Toast.makeText(this, "Checking file type…", Toast.LENGTH_SHORT).show();
        executor.execute(() -> {
            String detectedExt = probeVideoExtension(url, sc.proxyHeadersJson);
            if (detectedExt == null) detectedExt = detectVideoExtensionFromText(sc.title);
            final String finalExt = detectedExt != null ? detectedExt : ".mp4";
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                enqueueDownload(dm, sc, url, title, episodeLabel, finalExt);
            });
        });
    }

    private void holdLocalServer(String method, String url) {
        try {
            Class.forName("app.tubestream.extension.pencari.PencariMovieModule")
                .getMethod(method, Context.class, String.class)
                .invoke(null, getApplicationContext(), url);
        } catch (Throwable ignored) {
            // Built without PencariMovie
        }
    }

    private void enqueueDownload(
        DownloadManager dm,
        StremioClient.StreamCandidate sc,
        String url,
        String title,
        String episodeLabel,
        String resolvedExt
    ) {
        try {
            String fileName = buildDownloadFileName(title, episodeLabel, sc.quality, url, resolvedExt);
            DownloadManager.Request req = new DownloadManager.Request(Uri.parse(url));
            req.setTitle(fileName);
            req.setDescription(sc.addonName != null && !sc.addonName.isEmpty() ? sc.addonName : "TubeStream download");
            req.setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED);
            boolean wifiOnly = libraryStore.getWifiOnlyDownloads();
            req.setAllowedOverMetered(!wifiOnly);
            req.setAllowedNetworkTypes(wifiOnly
                ? DownloadManager.Request.NETWORK_WIFI
                : (DownloadManager.Request.NETWORK_WIFI | DownloadManager.Request.NETWORK_MOBILE));
            req.setAllowedOverRoaming(false);

            if (sc.proxyHeadersJson != null && !sc.proxyHeadersJson.isEmpty()) {
                try {
                    JSONObject headers = new JSONObject(sc.proxyHeadersJson);
                    Iterator<String> keys = headers.keys();
                    while (keys.hasNext()) {
                        String k = keys.next();
                        if (k == null) continue;
                        String lk = k.trim().toLowerCase();
                        if (lk.isEmpty() || "host".equals(lk) || "content-length".equals(lk) || "connection".equals(lk)) {
                            continue;
                        }
                        String v = headers.optString(k, "");
                        if (!v.isEmpty()) req.addRequestHeader(k.trim(), v);
                    }
                } catch (Throwable ignored) {}
            }

            boolean usedAppFolder = false;
            try {
                req.setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, fileName);
            } catch (SecurityException se) {
                usedAppFolder = true;
                req.setDestinationInExternalFilesDir(this, Environment.DIRECTORY_DOWNLOADS, fileName);
            }
            long downloadId = dm.enqueue(req);
            holdLocalServer("holdForDownload", url);
            LibraryStore.DownloadRecord rec = new LibraryStore.DownloadRecord();
            rec.downloadId = downloadId;
            rec.fileName = fileName;
            rec.title = title != null && !title.trim().isEmpty()
                ? (title.trim() + (episodeLabel != null && !episodeLabel.trim().isEmpty() ? " · " + episodeLabel.trim() : ""))
                : fileName;
            rec.quality = sc.quality != null ? sc.quality : "";
            rec.addonName = sc.addonName != null ? sc.addonName : "";
            rec.url = url;
            rec.usedAppFolder = usedAppFolder;
            rec.startedAtMs = System.currentTimeMillis();
            libraryStore.addDownload(rec);
            Toast.makeText(
                this,
                (wifiOnly ? "Queued (Wi-Fi only) · Track in Library: " : "Downloading · Track in Library: ") + fileName,
                Toast.LENGTH_LONG
            ).show();
        } catch (Throwable t) {
            Toast.makeText(this, "Could not start download. Try copying the link instead.", Toast.LENGTH_LONG).show();
        }
    }

    private static String detectVideoExtensionFromUrl(String url) {
        if (url == null || url.isEmpty()) return null;
        try {
            Uri uri = Uri.parse(url);
            String path = uri.getPath();
            String fromPath = detectVideoExtensionFromPath(path);
            if (fromPath != null) return fromPath;
            for (String key : new String[]{"filename", "file", "name", "ext"}) {
                String val = uri.getQueryParameter(key);
                String fromParam = detectVideoExtensionFromPath(val);
                if (fromParam != null) return fromParam;
                if (val != null) {
                    String lv = val.trim().toLowerCase(java.util.Locale.US);
                    if (!lv.startsWith(".")) lv = "." + lv;
                    if (isKnownVideoExt(lv)) return lv;
                }
            }
        } catch (Throwable ignored) {}
        return null;
    }

    private static String detectVideoExtensionFromPath(String raw) {
        if (raw == null || raw.isEmpty()) return null;
        String lp = raw.toLowerCase(java.util.Locale.US);
        int q = lp.indexOf('?');
        if (q >= 0) lp = lp.substring(0, q);
        for (String candidate : new String[]{".mkv", ".mp4", ".webm", ".avi", ".mov", ".ts"}) {
            if (lp.endsWith(candidate)) return candidate;
        }
        return null;
    }

    private static boolean isKnownVideoExt(String ext) {
        return ".mkv".equals(ext) || ".mp4".equals(ext) || ".webm".equals(ext)
            || ".avi".equals(ext) || ".mov".equals(ext) || ".ts".equals(ext);
    }

    private static String detectVideoExtensionFromText(String text) {
        if (text == null || text.isEmpty()) return null;
        java.util.regex.Matcher m = java.util.regex.Pattern
            .compile("\\.(mkv|mp4|webm|avi|mov|ts)(?![A-Za-z0-9])", java.util.regex.Pattern.CASE_INSENSITIVE)
            .matcher(text);
        if (m.find()) return "." + m.group(1).toLowerCase(java.util.Locale.US);
        return null;
    }

    private static String probeVideoExtension(String url, String proxyHeadersJson) {
        if (url == null || (!url.startsWith("https://") && !url.startsWith("http://"))) return null;
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL(url).openConnection();
            conn.setRequestMethod("HEAD");
            conn.setConnectTimeout(3000);
            conn.setReadTimeout(3000);
            conn.setInstanceFollowRedirects(false);
            if (proxyHeadersJson != null && !proxyHeadersJson.isEmpty()) {
                JSONObject headers = new JSONObject(proxyHeadersJson);
                Iterator<String> keys = headers.keys();
                while (keys.hasNext()) {
                    String k = keys.next();
                    if (k == null) continue;
                    String lk = k.trim().toLowerCase(java.util.Locale.US);
                    if (lk.isEmpty() || "host".equals(lk) || "content-length".equals(lk) || "connection".equals(lk)) {
                        continue;
                    }
                    String v = headers.optString(k, "");
                    if (!v.isEmpty()) conn.setRequestProperty(k.trim(), v);
                }
            }
            int code = conn.getResponseCode();
            if (code >= 200 && code < 300) {
                String disp = conn.getHeaderField("Content-Disposition");
                if (disp != null && !disp.isEmpty()) {
                    String fromDisp = detectVideoExtensionFromText(disp);
                    if (fromDisp != null) return fromDisp;
                }
                String ct = conn.getContentType();
                if (ct != null) {
                    String lct = ct.toLowerCase(java.util.Locale.US);
                    if (lct.contains("matroska") || lct.contains("mkv")) return ".mkv";
                    if (lct.contains("webm")) return ".webm";
                    if (lct.contains("quicktime")) return ".mov";
                    if (lct.contains("x-msvideo") || lct.contains("avi")) return ".avi";
                    if (lct.contains("mp2t")) return ".ts";
                    if (lct.contains("mp4")) return ".mp4";
                }
            }
        } catch (Throwable ignored) {
        } finally {
            if (conn != null) conn.disconnect();
        }
        return null;
    }

    private static boolean isAdaptivePlaylistUrl(String url) {
        String lower = url.toLowerCase();
        int q = lower.indexOf('?');
        if (q >= 0) lower = lower.substring(0, q);
        int h = lower.indexOf('#');
        if (h >= 0) lower = lower.substring(0, h);
        return lower.endsWith(".m3u8") || lower.endsWith(".mpd") || lower.contains("/playlist.m3u8");
    }

    private static String buildDownloadFileName(String title, String episodeLabel, String quality, String url) {
        return buildDownloadFileName(title, episodeLabel, quality, url, null);
    }

    private static String buildDownloadFileName(
        String title,
        String episodeLabel,
        String quality,
        String url,
        String resolvedExt
    ) {
        StringBuilder name = new StringBuilder();
        name.append(title != null && !title.trim().isEmpty() ? title.trim() : "video");
        if (episodeLabel != null && !episodeLabel.trim().isEmpty()) {
            String compact = episodeLabel.trim();
            int sep = compact.indexOf(" · ");
            if (sep > 0) compact = compact.substring(0, sep);
            name.append(" - ").append(compact);
        }
        if (quality != null && !quality.trim().isEmpty() && !"Auto".equalsIgnoreCase(quality.trim())) {
            name.append(" - ").append(quality.trim());
        }
        String sanitized = name.toString()
            .replaceAll("[\\\\/:*?\"<>|\\r\\n\\t]+", " ")
            .replaceAll("\\s+", " ")
            .trim();
        if (sanitized.length() > 80) sanitized = sanitized.substring(0, 80).trim();
        if (sanitized.isEmpty()) sanitized = "video";

        String ext = (resolvedExt != null && isKnownVideoExt(resolvedExt))
            ? resolvedExt
            : detectVideoExtensionFromUrl(url);
        if (ext == null) ext = ".mp4";
        return sanitized + ext;
    }

    private void renderDetailsEpisodes(DetailsPageState st) {
        if (st == null || activeDetails != st || st.episodesSlot == null) return;
        st.episodesSlot.removeAllViews();
        if (!"series".equals(st.type)) return;

        updatePlayButton(st);
        if (st.sortedEpisodes.isEmpty()) {
            if (st.metaLoading) {
                View bones = skeleton(4, 0, 76, false);
                bones.setPadding(0, dp(12), 0, 0);
                st.episodesSlot.addView(bones);
            } else {
                TextView none = label("No episode list was returned for this series.", 12, false, textSecondary);
                none.setPadding(0, dp(12), 0, dp(8));
                st.episodesSlot.addView(none);
            }
            return;
        }
        TextView epHeader = label("Episodes", 19, true, textPrimary);
        epHeader.setPadding(dp(4), 0, dp(4), dp(12));
        st.episodesSlot.addView(epHeader);

        // Season pills
        HorizontalScrollView seasonBar = new HorizontalScrollView(this);
        seasonBar.setHorizontalScrollBarEnabled(false);
        seasonBar.setNestedScrollingEnabled(false);
        seasonBar.setOverScrollMode(View.OVER_SCROLL_NEVER);
        LinearLayout seasonRow = new LinearLayout(this);
        seasonRow.setOrientation(LinearLayout.HORIZONTAL);
        for (int s : st.seasons) {
            boolean active = s == st.selectedSeason;
            Button sb = detailsChip(s == 0 ? "Specials" : ("Season " + s), active);
            sb.setOnClickListener(v -> {
                st.selectedSeason = s;
                renderDetailsEpisodes(st);
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(36)
            );
            lp.setMargins(0, 0, dp(8), dp(10));
            seasonRow.addView(sb, lp);
        }
        seasonBar.addView(seasonRow);
        st.episodesSlot.addView(seasonBar);

        // Bulk mark season watched toggle
        List<String> seasonEpIds = new ArrayList<>();
        boolean allSeasonWatched = true;
        for (JSONObject ep : st.sortedEpisodes) {
            if (ep.optInt("season", 1) != st.selectedSeason) continue;
            String eid = ep.optString("id", "");
            if (!eid.isEmpty()) {
                seasonEpIds.add(eid);
                if (!libraryStore.isWatched(eid)) allSeasonWatched = false;
            }
        }
        if (!seasonEpIds.isEmpty()) {
            final boolean markTarget = !allSeasonWatched;
            Button bulkBtn = outlineButton(allSeasonWatched ? "Unmark season watched" : "Mark season watched");
            bulkBtn.setTextSize(11f);
            bulkBtn.setOnClickListener(v -> {
                libraryStore.setManyWatched(seasonEpIds, markTarget);
                renderDetailsEpisodes(st);
            });
            LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(32)
            );
            blp.setMargins(0, 0, 0, dp(8));
            st.episodesSlot.addView(bulkBtn, blp);
        }

        // Episode cards — tapping switches active episode and loads its sources inline
        for (int i = 0; i < st.sortedEpisodes.size(); i++) {
            JSONObject ep = st.sortedEpisodes.get(i);
            if (ep.optInt("season", 1) != st.selectedSeason) continue;
            final String epId = ep.optString("id", "");
            final int sNum = ep.optInt("season", 1);
            final int eNum = ep.optInt("episode", i + 1);
            final String eTitle = ep.optString("title", "Episode " + eNum);
            final String epLabel = "S" + sNum + "E" + eNum + " · " + eTitle;
            final String nextVideoId = (i + 1 < st.sortedEpisodes.size())
                ? st.sortedEpisodes.get(i + 1).optString("id", null) : null;

            long posMs = libraryStore.getPositionMs(epId);
            boolean watched = libraryStore.isWatched(epId);
            boolean selected = epId.equals(st.selectedVideoId);

            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setBackground(pressable(roundedBg(
                selected ? accentContainerColor : withAlpha(textPrimary, 13), 20,
                selected ? accentColor : withAlpha(textPrimary, 23),
                1
            )));
            row.setPadding(dp(10), dp(10), dp(12), dp(10));

            String thumbUrl = ep.optString("thumbnail", "");
            if (!thumbUrl.isEmpty()) {
                ImageView thumb = new ImageView(this);
                thumb.setScaleType(ImageView.ScaleType.CENTER_CROP);
                thumb.setBackground(roundedBg(surface2Color, 10, 0, 0));
                PosterLoader.load(thumb, thumbUrl, dp(108), dp(10));
                LinearLayout.LayoutParams tLp = new LinearLayout.LayoutParams(dp(108), dp(62));
                tLp.rightMargin = dp(12);
                row.addView(thumb, tLp);
            }

            LinearLayout texts = new LinearLayout(this);
            texts.setOrientation(LinearLayout.VERTICAL);
            TextView epTitleTv = label(eNum + ". " + eTitle, 13, true, textPrimary);
            epTitleTv.setMaxLines(2);
            epTitleTv.setEllipsize(TextUtils.TruncateAt.END);
            texts.addView(epTitleTv);

            String sub = watched ? "Watched" : (posMs > 5000L ? "Resume at " + formatMs(posMs)
                : (selected ? "Selected" : ""));
            if (!sub.isEmpty()) {
                TextView epSubTv = label(sub, 11, false, selected ? onAccentContainerColor : textSecondary);
                epSubTv.setPadding(0, dp(3), 0, 0);
                texts.addView(epSubTv);
            }
            row.addView(texts, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            ImageView state = new ImageView(this);
            state.setImageDrawable(UiIcons.get(watched ? "check" : "play", watched ? textSecondary : onAccentContainerColor));
            LinearLayout.LayoutParams stLp = new LinearLayout.LayoutParams(dp(18), dp(18));
            stLp.leftMargin = dp(10);
            row.addView(state, stLp);

            row.setOnClickListener(v -> {
                if (activeDetails != st) return;
                st.selectedVideoId = epId;
                st.selectedEpisodeLabel = epLabel;
                st.selectedNextVideoId = nextVideoId;
                renderDetailsEpisodes(st);
                startDetailsStreamLoad(st, detailsGeneration);
                scrollToSources(st);
            });

            LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            );
            rlp.setMargins(0, 0, 0, dp(6));
            st.episodesSlot.addView(row, rlp);
        }
    }

    // ==================== UI HELPERS ====================
    private List<CatalogRef> collectCatalogs(String filterType) {
        return collectCatalogs(filterType, true);
    }

    private List<CatalogRef> collectCatalogs(String filterType, boolean excludeSearchOnly) {
        List<CatalogRef> out = new ArrayList<>();
        for (LoadedAddon addon : addons) {
            if (!addonStore.isEnabled(addon.manifestUrl)) continue;
            JSONArray cats = addon.manifest.optJSONArray("catalogs");
            if (cats == null) continue;
            for (int i = 0; i < cats.length(); i++) {
                JSONObject c = cats.optJSONObject(i);
                if (c == null) continue;
                String t = c.optString("type", "").trim();
                String id = c.optString("id", "").trim();
                String name = c.optString("name", t);
                if (t.isEmpty() || id.isEmpty()) continue;
                if (!"all".equals(filterType) && !filterType.equals(t)) continue;
                if (excludeSearchOnly && isSearchOnlyCatalog(c)) continue;
                boolean showInHome = c.optBoolean("showInHome", true);
                out.add(new CatalogRef(addon, t, id, formatCatalogHeading(name, t), showInHome));
            }
        }
        return out;
    }

    private static String formatCatalogHeading(String rawName, String type) {
        String name = rawName != null ? rawName.trim() : "";
        String t = type != null ? type.trim().toLowerCase(java.util.Locale.US) : "";
        if (name.isEmpty()) {
            if ("movie".equals(t)) return "Movies";
            if ("series".equals(t)) return "Series";
            return t.isEmpty() ? "Catalog" : (Character.toUpperCase(t.charAt(0)) + t.substring(1));
        }
        String lower = name.toLowerCase(java.util.Locale.US);
        if ("movie".equals(t)) {
            if (!lower.contains("movie") && !lower.contains("film")) return name + " Movies";
            return name;
        }
        if ("series".equals(t)) {
            if (!lower.contains("series") && !lower.contains("show") && !lower.contains("tv")) return name + " Series";
            return name;
        }
        if (!t.isEmpty() && !lower.contains(t)) {
            return name + " " + Character.toUpperCase(t.charAt(0)) + t.substring(1);
        }
        return name;
    }

    private List<CatalogRef> collectSearchCatalogs() {
        List<CatalogRef> preferred = new ArrayList<>();
        List<CatalogRef> other = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (LoadedAddon addon : addons) {
            if (!addonStore.isEnabled(addon.manifestUrl)) continue;
            JSONArray cats = addon.manifest.optJSONArray("catalogs");
            if (cats == null) continue;
            for (int i = 0; i < cats.length(); i++) {
                JSONObject c = cats.optJSONObject(i);
                if (c == null || !catalogSupportsSearch(c)) continue;
                String t = c.optString("type", "").trim();
                String id = c.optString("id", "").trim();
                String name = c.optString("name", t);
                if (t.isEmpty() || id.isEmpty()) continue;
                String key = addon.manifestUrl + "|" + t + "|" + id;
                if (!seen.add(key)) continue;
                CatalogRef ref = new CatalogRef(addon, t, id, formatCatalogHeading(name, t), false);
                if ("movie".equals(t) || "series".equals(t)) {
                    preferred.add(ref);
                } else {
                    other.add(ref);
                }
            }
        }
        List<CatalogRef> out = new ArrayList<>(preferred);
        out.addAll(other);
        return out.size() > 24 ? out.subList(0, 24) : out;
    }

    private boolean catalogSupportsSearch(JSONObject catalog) {
        JSONArray extra = catalog.optJSONArray("extra");
        if (extra != null) {
            for (int i = 0; i < extra.length(); i++) {
                JSONObject e = extra.optJSONObject(i);
                if (e != null && "search".equals(e.optString("name", ""))) {
                    return true;
                }
            }
        }
        JSONArray extraSupported = catalog.optJSONArray("extraSupported");
        if (extraSupported != null) {
            for (int i = 0; i < extraSupported.length(); i++) {
                if ("search".equals(extraSupported.optString(i, ""))) {
                    return true;
                }
            }
        }
        return false;
    }

    private boolean isSearchOnlyCatalog(JSONObject catalog) {
        JSONArray extra = catalog.optJSONArray("extra");
        if (extra == null) return false;
        for (int i = 0; i < extra.length(); i++) {
            JSONObject e = extra.optJSONObject(i);
            if (e != null && "search".equals(e.optString("name", "")) && e.optBoolean("isRequired", false)) {
                return true;
            }
        }
        return false;
    }

    private interface OnMetaAction {
        void onAction(JSONObject item);
    }

    private boolean isTabletWidth() {
        android.content.res.Configuration cfg = getResources().getConfiguration();
        return cfg.screenWidthDp >= 600 || cfg.smallestScreenWidthDp >= 600;
    }

    private boolean isExpandedTablet() {
        return getResources().getConfiguration().screenWidthDp >= 840;
    }

    private int responsiveGridCols() {
        int wDp = getResources().getConfiguration().screenWidthDp;
        String widthPreset = libraryStore != null ? libraryStore.getPosterWidthPreset() : "standard";
        boolean compact = "compact".equals(widthPreset) || "dense".equals(widthPreset);
        boolean wide = "comfort".equals(widthPreset) || "large".equals(widthPreset)
            || (libraryStore != null && libraryStore.getLandscapePosters());
        int cols;
        if (wDp >= 1000) cols = compact ? 7 : 6;
        else if (wDp >= 840) cols = compact ? 6 : 5;
        else if (wDp >= 600) cols = compact ? 5 : 4;
        else cols = compact ? 4 : 3;
        if (wide && cols > 2) cols -= 1;
        return cols;
    }

    private void renderPosterGrid(LinearLayout parent, List<JSONObject> items, String fallbackType, OnMetaAction removeAction) {
        final int cols = responsiveGridCols();
        final int gap = dp(isTabletWidth() ? 6 : 4);
        LinearLayout row = null;
        for (int i = 0; i < items.size(); i++) {
            int col = i % cols;
            if (col == 0) {
                row = new LinearLayout(this);
                row.setOrientation(LinearLayout.HORIZONTAL);
                LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                rlp.setMargins(0, 0, 0, dp(isTabletWidth() ? 12 : 8));
                parent.addView(row, rlp);
            }
            JSONObject item = items.get(i);
            FrameLayout cell = new FrameLayout(this);
            View card = posterCardFromMeta(item, fallbackType, true, 0);
            cell.addView(card, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            if (removeAction != null) {
                TextView rm = label("×", 14, true, Color.WHITE);
                rm.setGravity(Gravity.CENTER);
                rm.setBackground(roundedBg(Color.argb(200, 18, 18, 22), 12, 0, 0));
                rm.setOnClickListener(v -> removeAction.onAction(item));
                FrameLayout.LayoutParams xlp = new FrameLayout.LayoutParams(dp(24), dp(24), Gravity.TOP | Gravity.END);
                xlp.setMargins(0, dp(4), dp(4), 0);
                cell.addView(rm, xlp);
            }
            LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            clp.setMargins(col == 0 ? 0 : gap, 0, col == cols - 1 ? 0 : gap, 0);
            row.addView(cell, clp);
        }
        int rem = items.size() % cols;
        if (row != null && rem != 0) {
            for (int j = rem; j < cols; j++) {
                LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(0, 1, 1f);
                slp.setMargins(j == 0 ? 0 : gap, 0, j == cols - 1 ? 0 : gap, 0);
                row.addView(new View(this), slp);
            }
        }
    }

    private View posterCardFromMeta(JSONObject m, String fallbackType, boolean fillWidth, int progressPct) {
        return posterCardFromMeta(m, fallbackType, fillWidth, progressPct, false, null, null);
    }

    private View posterCardFromMeta(
        JSONObject m, String fallbackType, boolean fillWidth, int progressPct,
        boolean fromContinueWatching, String resumeVideoId, String resumeEpisodeLabel
    ) {
        String id = m.optString("id", "");
        String type = m.optString("type", fallbackType);
        String name = m.optString("name", "Untitled");
        String poster = libraryStore.resolveCustomPosterUrl(id, type, m.optString("poster", ""));
        String backdrop = m.optString("background", "");
        String sub = m.optString("releaseInfo", "");

        int prefWidthDp = libraryStore.getPosterWidthDp();
        int prefHeightDp = libraryStore.getPosterHeightDp();
        int posterRadiusDp = libraryStore.getPosterRadiusDp();
        boolean landscape = libraryStore.getLandscapePosters();
        boolean showBackdropLogo = landscape && libraryStore.getAlwaysBackdropLogo() && !backdrop.isEmpty();
        boolean showInLibBadge = libraryStore.getShowInLibraryBadge() && libraryStore.isSaved(id, type);
        boolean hideLabels = libraryStore.getHidePosterLabels();
        boolean applyDepth = libraryStore.getDepthEnabled()
            && (fromContinueWatching ? libraryStore.getDepthApplyCW() : libraryStore.getDepthApplyPosters());
        float aspectRatio = landscape ? (9f / 16f) : 1.5f;

        int cols = responsiveGridCols();
        int cardW = fillWidth ? ViewGroup.LayoutParams.MATCH_PARENT : dp(prefWidthDp);
        final int gridColW = Math.max(dp(84), (getResources().getDisplayMetrics().widthPixels - dp(40)) / cols);
        final int posterH = fillWidth ? Math.round(gridColW * aspectRatio) : dp(prefHeightDp);

        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        if (!fillWidth) {
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(cardW, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.setMargins(0, 0, dp(8), 0);
            card.setLayoutParams(lp);
        }

        // Flat container + pre-rounded Bitmap corners (aspect ratio, corner radius, depth & badge follow Cards tab)
        FrameLayout frame = fillWidth ? new FrameLayout(this) {
            @Override
            protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
                int w = MeasureSpec.getSize(widthMeasureSpec);
                int h = w > 0 ? Math.round(w * aspectRatio) : posterH;
                super.onMeasure(
                    MeasureSpec.makeMeasureSpec(w, MeasureSpec.EXACTLY),
                    MeasureSpec.makeMeasureSpec(h, MeasureSpec.EXACTLY)
                );
            }
        } : new FrameLayout(this);
        frame.setBackground(roundedBg(surfaceColor, posterRadiusDp, 0, 0));
        if (posterRadiusDp > 0) {
            frame.setClipToOutline(true);
            frame.setOutlineProvider(new android.view.ViewOutlineProvider() {
                @Override
                public void getOutline(View view, android.graphics.Outline outline) {
                    outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), dp(posterRadiusDp));
                }
            });
        }
        ImageView img = new ImageView(this);
        img.setScaleType(ImageView.ScaleType.CENTER_CROP);
        frame.addView(img, new FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            fillWidth ? ViewGroup.LayoutParams.MATCH_PARENT : posterH
        ));
        PosterLoader.load(img, showBackdropLogo ? backdrop : poster, fillWidth ? gridColW : dp(prefWidthDp), dp(posterRadiusDp));

        addDepthOverlay(frame, posterRadiusDp, applyDepth);

        if (showBackdropLogo) {
            View bShade = new View(this);
            bShade.setBackground(new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{Color.TRANSPARENT, Color.argb(190, 0, 0, 0)}
            ));
            frame.addView(bShade, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            TextView bLogo = label(name.toUpperCase(Locale.US), 9, true, Color.WHITE);
            bLogo.setTag("title_font");
            bLogo.setTypeface(resolveTypeface(true, true));
            bLogo.setSingleLine(true);
            bLogo.setEllipsize(TextUtils.TruncateAt.END);
            FrameLayout.LayoutParams blLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM);
            blLp.setMargins(dp(6), 0, dp(6), dp(5));
            frame.addView(bLogo, blLp);
        }

        if (showInLibBadge) {
            TextView libBadge = label("In library", 8, true, onAccentColor);
            libBadge.setPadding(dp(6), dp(2), dp(6), dp(2));
            libBadge.setBackground(roundedBg(accentColor, 999, 0, 0));
            FrameLayout.LayoutParams lbLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.TOP | Gravity.END);
            lbLp.setMargins(0, dp(5), dp(5), 0);
            frame.addView(libBadge, lbLp);
        }

        if (progressPct > 0) {
            frame.setClipToOutline(true);
            View track = new View(this);
            track.setBackgroundColor(Color.argb(64, 255, 255, 255));
            frame.addView(track, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(3), Gravity.BOTTOM));
            LinearLayout fillWrap = new LinearLayout(this);
            fillWrap.setOrientation(LinearLayout.HORIZONTAL);
            View fill = new View(this);
            fill.setBackgroundColor(accentColor);
            fillWrap.addView(fill, new LinearLayout.LayoutParams(0, dp(3), progressPct));
            fillWrap.addView(new View(this), new LinearLayout.LayoutParams(0, dp(3), Math.max(0, 100 - progressPct)));
            frame.addView(fillWrap, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(3), Gravity.BOTTOM));
        }
        card.addView(frame, new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            fillWidth ? ViewGroup.LayoutParams.WRAP_CONTENT : posterH
        ));

        if (!hideLabels) {
            TextView t = label(name, 11, true, textPrimary);
            t.setTag("title_font");
            t.setTypeface(resolveTypeface(true, true));
            t.setSingleLine(true);
            t.setEllipsize(TextUtils.TruncateAt.END);
            t.setIncludeFontPadding(false);
            t.setPadding(dp(1), dp(4), dp(1), 0);
            card.addView(t);
        }

        if (libraryStore.getShowPosterYear() && !sub.isEmpty()) {
            TextView s = label(sub, 10, false, textSecondary);
            s.setSingleLine(true);
            s.setEllipsize(TextUtils.TruncateAt.END);
            s.setIncludeFontPadding(false);
            s.setPadding(dp(1), !hideLabels ? dp(1) : dp(4), dp(1), 0);
            card.addView(s);
        }

        if (isCollectionMeta(m, fallbackType)) {
            card.setOnClickListener(v -> {
                LibraryStore.AddonCollectionFolder f = LibraryStore.parseCollectionFolder(m, "");
                if (f != null) {
                    activeAddonCollection = f;
                    renderActiveTab();
                } else {
                    openCardTarget(id, type, name, poster, m, fromContinueWatching, resumeVideoId, resumeEpisodeLabel);
                }
            });
        } else {
            card.setOnClickListener(v -> openCardTarget(id, type, name, poster, m, fromContinueWatching, resumeVideoId, resumeEpisodeLabel));
            // Long press always opens the details page, even when a tap plays instantly
            card.setOnLongClickListener(v -> {
                openDetailsDialog(id, type, name, poster, m);
                return true;
            });
        }
        return card;
    }

    private interface StringCallback {
        void onSelect(String value);
    }

    private interface BoolCallback {
        void onToggle(boolean value);
    }

    private View segmentedRow(String[][] options, String current, StringCallback onSelect) {
        final boolean wrapRows = options.length >= 5;
        final LinearLayout container = new LinearLayout(this);
        if (wrapRows) {
            container.setOrientation(LinearLayout.VERTICAL);
        } else {
            container.setOrientation(LinearLayout.HORIZONTAL);
            if (materialMode) {
                container.setBackground(roundedBg(surface2Color, 999, 0, 0));
            } else {
                container.setBackground(roundedBg(darkMode ? surface2Color : bgColor, 10, dividerColor, 1));
            }
            container.setPadding(dp(3), dp(3), dp(3), dp(3));
        }

        final TextView[] cells = new TextView[options.length];
        final String[] activeRef = {current};
        final int activeRadius = materialMode ? 999 : 8;
        final int inactiveBg = materialMode ? surface2Color : bgColor;

        Runnable applyStyles = () -> {
            for (int j = 0; j < cells.length; j++) {
                boolean nowActive = options[j][0].equals(activeRef[0]);
                cells[j].setTypeface(nowActive ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
                cells[j].setTextColor(nowActive ? onAccentColor : textPrimary);
                if (nowActive) {
                    cells[j].setBackground(roundedBg(accentColor, activeRadius, 0, 0));
                } else if (wrapRows) {
                    cells[j].setBackground(roundedBg(inactiveBg, activeRadius, materialMode ? 0 : dividerColor, materialMode ? 0 : 1));
                } else {
                    HostUiBridge.applyBoundedRipple(cells[j]);
                }
            }
        };

        LinearLayout currentRow = wrapRows ? null : container;
        for (int i = 0; i < options.length; i++) {
            if (wrapRows && (i == 0 || i == 3)) {
                currentRow = new LinearLayout(this);
                currentRow.setOrientation(LinearLayout.HORIZONTAL);
                LinearLayout.LayoutParams rLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
                );
                if (i > 0) rLp.topMargin = dp(6);
                container.addView(currentRow, rLp);
            }
            final String[] opt = options[i];
            TextView tv = new TextView(this);
            tv.setText(opt[1]);
            tv.setTextSize(12f);
            tv.setGravity(Gravity.CENTER);
            tv.setIncludeFontPadding(false);
            tv.setSingleLine(true);
            tv.setEllipsize(TextUtils.TruncateAt.END);
            tv.setPadding(dp(6), dp(9), dp(6), dp(9));
            tv.setClickable(true);
            cells[i] = tv;
            tv.setOnClickListener(v -> {
                if (opt[0].equals(activeRef[0])) return;
                activeRef[0] = opt[0];
                applyStyles.run();
                onSelect.onSelect(opt[0]);
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(36), 1f);
            if (wrapRows && i != 0 && i != 3) lp.leftMargin = dp(6);
            currentRow.addView(tv, lp);
        }
        applyStyles.run();
        return container;
    }

    private Spinner styledSpinner(String[] items, int selectedIdx) {
        Spinner sp = new Spinner(this);
        ArrayAdapter<String> adapter = new ArrayAdapter<String>(this, android.R.layout.simple_spinner_item, items) {
            @Override
            public View getView(int pos, View convertView, ViewGroup parent) {
                TextView tv = (TextView) super.getView(pos, convertView, parent);
                tv.setTextColor(textPrimary);
                tv.setTextSize(12f);
                tv.setSingleLine(true);
                tv.setEllipsize(TextUtils.TruncateAt.END);
                tv.setPadding(dp(10), 0, dp(6), 0);
                return tv;
            }
            @Override
            public View getDropDownView(int pos, View convertView, ViewGroup parent) {
                TextView tv = (TextView) super.getDropDownView(pos, convertView, parent);
                tv.setTextColor(textPrimary);
                tv.setBackgroundColor(surfaceColor);
                tv.setPadding(dp(12), dp(10), dp(12), dp(10));
                return tv;
            }
        };
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        sp.setAdapter(adapter);
        sp.setSelection(Math.max(0, Math.min(items.length - 1, selectedIdx)));
        sp.setBackground(roundedBg(surfaceColor, 10, dividerColor, 1));
        return sp;
    }

    private LinearLayout settingsCard() {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(roundedBg(surfaceColor, materialMode ? 20 : 18, materialMode ? 0 : dividerColor, materialMode ? 0 : 1));
        card.setPadding(dp(13), dp(13), dp(13), dp(13));
        return card;
    }

    /** High-contrast accent tint suitable for text and icons over dark or light cards. */
    private int readableAccentColor() {
        return darkMode
            ? CustomColors.mix(accentColor, Color.WHITE, 0.48f)
            : CustomColors.mix(accentColor, Color.BLACK, 0.28f);
    }

    private int statusGreenText() {
        return darkMode ? Color.rgb(110, 231, 183) : Color.rgb(4, 120, 87);
    }

    private int statusAmberText() {
        return darkMode ? Color.rgb(253, 230, 138) : Color.rgb(146, 64, 14);
    }

    private int statusAmberDot() {
        return Color.rgb(251, 191, 36);
    }

    private int statusRedText() {
        return darkMode ? Color.rgb(252, 165, 165) : Color.rgb(185, 28, 28);
    }

    private int softTint(int color, int alpha) {
        return Color.argb(alpha, Color.red(color), Color.green(color), Color.blue(color));
    }

    private int subtleInnerFill() {
        return darkMode ? Color.argb(110, 18, 18, 26) : Color.argb(18, 15, 23, 42);
    }

    private View compactSectionHead(String title, String badgeText, boolean first) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(4), dp(first ? 4 : 16), dp(4), dp(8));
        TextView tv = label(title.toUpperCase(Locale.US), 11, true, textSecondary);
        tv.setLetterSpacing(0.06f);
        row.addView(tv, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        if (badgeText != null && !badgeText.isEmpty()) {
            TextView badge = label(badgeText, 10, true, readableAccentColor());
            badge.setPadding(dp(8), dp(3), dp(8), dp(3));
            badge.setBackground(roundedBg(
                softTint(accentColor, darkMode ? 52 : 34),
                999,
                softTint(accentColor, darkMode ? 96 : 64),
                1
            ));
            row.addView(badge);
        }
        return row;
    }

    private Button tintedPillButton(String text, int baseColor) {
        int fg = baseColor == accentColor ? readableAccentColor() : baseColor;
        Button b = new Button(this);
        b.setText(text);
        b.setAllCaps(false);
        b.setTextSize(12f);
        b.setTypeface(resolveTypeface(true, false));
        b.setTextColor(fg);
        b.setIncludeFontPadding(false);
        b.setGravity(Gravity.CENTER);
        b.setMinHeight(0);
        b.setMinimumHeight(0);
        b.setMinWidth(0);
        b.setMinimumWidth(0);
        b.setSingleLine(true);
        b.setEllipsize(TextUtils.TruncateAt.END);
        b.setPadding(dp(12), dp(6), dp(12), dp(6));
        b.setBackground(pressable(roundedBg(
            softTint(baseColor, darkMode ? 48 : 30),
            999,
            softTint(baseColor, darkMode ? 105 : 70),
            1
        )));
        b.setStateListAnimator(null);
        return b;
    }

    private Button dangerPillButton(String text) {
        int base = Color.rgb(248, 113, 113);
        Button b = tintedPillButton(text, base);
        b.setTextColor(statusRedText());
        b.setBackground(pressable(roundedBg(
            softTint(base, darkMode ? 32 : 24),
            999,
            softTint(base, darkMode ? 88 : 68),
            1
        )));
        return b;
    }

    private FrameLayout compactIconSquare(String iconName, String desc, boolean danger, boolean disabled, Runnable onClick) {
        FrameLayout box = new FrameLayout(this);
        box.setContentDescription(desc);
        int baseRed = Color.rgb(248, 113, 113);
        int fill = danger ? softTint(baseRed, darkMode ? 28 : 20) : subtleInnerFill();
        int stroke = danger ? softTint(baseRed, darkMode ? 76 : 56) : dividerColor;
        int tint = danger ? statusRedText() : textPrimary;
        box.setBackground(pressable(roundedBg(fill, 9, stroke, 1)));
        ImageView iv = new ImageView(this);
        iv.setImageDrawable(UiIcons.get(iconName, tint));
        box.addView(iv, new FrameLayout.LayoutParams(dp(15), dp(15), Gravity.CENTER));
        box.setAlpha(disabled ? 0.35f : 1f);
        box.setEnabled(!disabled);
        box.setClickable(!disabled);
        if (!disabled && onClick != null) box.setOnClickListener(v -> onClick.run());
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(32), dp(32));
        lp.leftMargin = dp(5);
        box.setLayoutParams(lp);
        return box;
    }

    private TextView filterChipPill(String text, boolean active, Runnable onClick) {
        TextView chip = label(text, 11, true, active ? Color.WHITE : textSecondary);
        if (active) chip.setTextColor(onAccentColor);
        chip.setPadding(dp(12), dp(6), dp(12), dp(6));
        chip.setBackground(pressable(roundedBg(
            active ? accentColor : subtleInnerFill(),
            999,
            active ? softTint(Color.WHITE, 45) : dividerColor,
            1
        )));
        chip.setOnClickListener(v -> onClick.run());
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
        );
        lp.rightMargin = dp(6);
        chip.setLayoutParams(lp);
        return chip;
    }

    private View statusBadgeChip(String text, int dotColor, boolean okTint) {
        LinearLayout pill = new LinearLayout(this);
        pill.setOrientation(LinearLayout.HORIZONTAL);
        pill.setGravity(Gravity.CENTER_VERTICAL);
        pill.setPadding(dp(9), dp(4), dp(9), dp(4));
        int fill = okTint ? softTint(Color.rgb(52, 211, 153), darkMode ? 40 : 28) : subtleInnerFill();
        int stroke = okTint ? softTint(Color.rgb(52, 211, 153), darkMode ? 80 : 60) : dividerColor;
        pill.setBackground(roundedBg(fill, 999, stroke, 1));
        if (dotColor != 0) {
            View dot = new View(this);
            dot.setBackground(roundedBg(dotColor, 999, 0, 0));
            LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(dp(6), dp(6));
            dlp.rightMargin = dp(5);
            pill.addView(dot, dlp);
        }
        TextView tv = label(text, 10, true, okTint ? statusGreenText() : textPrimary);
        pill.addView(tv);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
        );
        lp.rightMargin = dp(6);
        pill.setLayoutParams(lp);
        return pill;
    }

    private LinearLayout.LayoutParams switchParams() {
        return new LinearLayout.LayoutParams(dp(materialMode ? 46 : 44), dp(materialMode ? 28 : 26));
    }

    private View searchFieldBox(String hint, String value, EditText[] outField) {
        LinearLayout wrap = new LinearLayout(this);
        wrap.setOrientation(LinearLayout.HORIZONTAL);
        wrap.setGravity(Gravity.CENTER_VERTICAL);
        wrap.setBackground(roundedBg(subtleInnerFill(), 13, dividerColor, 1));
        wrap.setPadding(dp(12), dp(2), dp(12), dp(2));

        ImageView icon = new ImageView(this);
        icon.setImageDrawable(UiIcons.get("search", textSecondary));
        LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(dp(16), dp(16));
        ilp.rightMargin = dp(8);
        wrap.addView(icon, ilp);

        EditText field = new EditText(this);
        field.setHint(hint);
        field.setText(value);
        field.setSingleLine(true);
        field.setTextSize(12.5f);
        field.setTextColor(textPrimary);
        field.setHintTextColor(textSecondary);
        field.setBackgroundColor(Color.TRANSPARENT);
        field.setPadding(0, dp(9), 0, dp(9));
        wrap.addView(field, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        outField[0] = field;
        return wrap;
    }

    private FrameLayout buildSwitch(boolean checked) {
        FrameLayout track = new FrameLayout(this);
        View thumb = new View(this);
        int thumbDp = materialMode ? 20 : 18;
        int marginDp = materialMode ? 4 : 3;
        FrameLayout.LayoutParams tLp = new FrameLayout.LayoutParams(dp(thumbDp), dp(thumbDp), Gravity.CENTER_VERTICAL | Gravity.START);
        tLp.setMargins(dp(marginDp), 0, dp(marginDp), 0);
        track.addView(thumb, tLp);
        setSwitchChecked(track, checked);
        return track;
    }

    private void setSwitchChecked(FrameLayout track, boolean checked) {
        if (track == null || track.getChildCount() == 0) return;
        track.setTag(checked);
        int offFill = materialMode ? surface2Color : (darkMode ? surface2Color : bgColor);
        int offStroke = materialMode ? 0 : 1;
        track.setBackground(roundedBg(
            checked ? accentColor : offFill,
            materialMode ? 14 : 13,
            checked ? 0 : dividerColor,
            checked ? 0 : offStroke
        ));
        View thumb = track.getChildAt(0);
        thumb.setBackground(roundedBg(checked ? Color.WHITE : textSecondary, materialMode ? 10 : 9, 0, 0));
        if (thumb.getLayoutParams() instanceof FrameLayout.LayoutParams tLp) {
            tLp.gravity = Gravity.CENTER_VERTICAL | (checked ? Gravity.END : Gravity.START);
            thumb.setLayoutParams(tLp);
        }
    }

    private View toggleRow(String title, String sub, boolean checked, BoolCallback onToggle) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinimumHeight(dp(50));
        row.setPadding(dp(4), dp(10), dp(4), dp(10));
        HostUiBridge.applyBoundedRipple(row);

        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);
        texts.setPadding(0, 0, dp(12), 0);
        texts.addView(label(title, 13, false, textPrimary));
        texts.addView(label(sub, 11, false, textSecondary));
        row.addView(texts, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        FrameLayout sw = buildSwitch(checked);
        row.addView(sw, new LinearLayout.LayoutParams(dp(materialMode ? 46 : 44), dp(materialMode ? 28 : 26)));
        row.setTag(sw);

        row.setOnClickListener(v -> {
            boolean cur = Boolean.TRUE.equals(sw.getTag());
            boolean next = !cur;
            setSwitchChecked(sw, next);
            onToggle.onToggle(next);
        });
        return row;
    }

    private View actionRow(String title, String sub, Runnable action) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.VERTICAL);
        row.setMinimumHeight(dp(48));
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(4), dp(9), dp(4), dp(9));
        HostUiBridge.applyBoundedRipple(row);
        row.addView(label(title, 13, false, textPrimary));
        row.addView(label(sub, 11, false, textSecondary));
        row.setOnClickListener(v -> action.run());
        return row;
    }

    private View listRow(String title, String sub, View.OnClickListener click) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.VERTICAL);
        row.setPadding(dp(4), dp(10), dp(4), dp(10));
        HostUiBridge.applyBoundedRipple(row);
        row.addView(label(title, 13, true, textPrimary));
        if (sub != null && !sub.isEmpty()) row.addView(label(sub, 11, false, textSecondary));
        row.setOnClickListener(click);
        row.addView(divider());
        return row;
    }

    private LibraryStore.SavedItem makeSavedItem(String id, String type, String name, String poster, String year, String rating) {
        LibraryStore.SavedItem si = new LibraryStore.SavedItem();
        si.id = id; si.type = type; si.name = name; si.poster = poster; si.year = year; si.rating = rating;
        return si;
    }

    private Drawable pressable(Drawable content) {
        return new RippleDrawable(ColorStateList.valueOf(darkMode ? 0x33FFFFFF : 0x22000000), content, null);
    }

    private TextView groupHeader(String text) {
        TextView tv = label(text, 12, true, textSecondary);
        tv.setPadding(dp(14), dp(18), 0, dp(8));
        return tv;
    }

    /** Pulsing grey blocks shown while something is loading. */
    private View skeleton(int count, int widthDp, int heightDp, boolean horizontal) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(horizontal ? LinearLayout.HORIZONTAL : LinearLayout.VERTICAL);
        box.setContentDescription("Loading");
        for (int i = 0; i < count; i++) {
            View block = new View(this);
            block.setBackground(roundedBg(surfaceColor, 12, 0, 0));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                widthDp > 0 ? dp(widthDp) : ViewGroup.LayoutParams.MATCH_PARENT, dp(heightDp));
            lp.setMargins(0, 0, horizontal ? dp(10) : 0, horizontal ? 0 : dp(8));
            box.addView(block, lp);
        }
        android.animation.ObjectAnimator pulse = android.animation.ObjectAnimator.ofFloat(box, View.ALPHA, 1f, 0.4f);
        pulse.setDuration(700);
        pulse.setRepeatCount(android.animation.ValueAnimator.INFINITE);
        pulse.setRepeatMode(android.animation.ValueAnimator.REVERSE);
        box.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
            @Override public void onViewAttachedToWindow(View v) { pulse.start(); }
            @Override public void onViewDetachedFromWindow(View v) { pulse.cancel(); }
        });
        return box;
    }

    /** Icon, title, explanation and an optional next step, for screens with nothing to show yet. */
    private View emptyState(String icon, String title, String text, String action, Runnable onAction) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setGravity(Gravity.CENTER_HORIZONTAL);
        box.setPadding(dp(20), dp(24), dp(20), dp(24));
        box.setBackground(roundedBg(surfaceColor, 18, 0, 0));
        ImageView iv = new ImageView(this);
        iv.setImageDrawable(UiIcons.get(icon, textSecondary));
        box.addView(iv, new LinearLayout.LayoutParams(dp(34), dp(34)));
        TextView heading = label(title, 15, true, textPrimary);
        heading.setGravity(Gravity.CENTER);
        heading.setPadding(0, dp(10), 0, 0);
        box.addView(heading);
        TextView body = label(text, 12, false, textSecondary);
        body.setGravity(Gravity.CENTER);
        body.setPadding(0, dp(4), 0, 0);
        box.addView(body);
        if (action != null) {
            Button b = primaryRoundedButton(action);
            b.setOnClickListener(v -> onAction.run());
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(40));
            lp.topMargin = dp(14);
            box.addView(b, lp);
        }
        return box;
    }

    private TextView sectionHeader(String text) {
        TextView tv = label(text, 13, true, textPrimary);
        tv.setLetterSpacing(-0.015f);
        tv.setPadding(dp(2), dp(16), 0, dp(7));
        return tv;
    }

    private TextView homeSectionHeader(String text) {
        TextView tv = label(text, 13, true, textPrimary);
        tv.setLetterSpacing(-0.015f);
        tv.setPadding(dp(2), dp(6), 0, dp(4));
        return tv;
    }

    private Typeface resolveEmbeddedBaseTypeface() {
        if (embeddedFontChecked) return embeddedBaseTypeface;
        synchronized (StremioActivity.class) {
            if (embeddedFontChecked) return embeddedBaseTypeface;
            try {
                String[] list = getAssets().list("fonts");
                if (list != null && list.length > 0) {
                    java.util.Arrays.sort(list);
                    for (String name : list) {
                        if (name == null || name.startsWith(".")) continue;
                        String lower = name.toLowerCase(Locale.US);
                        if (!lower.endsWith(".otf") && !lower.endsWith(".ttf")) continue;
                        try {
                            Typeface tf = Typeface.createFromAsset(getAssets(), "fonts/" + name);
                            if (tf != null) {
                                embeddedBaseTypeface = tf;
                                embeddedFontFileName = name;
                                break;
                            }
                        } catch (Throwable ignored) {}
                    }
                }
            } catch (Throwable ignored) {}
            embeddedFontChecked = true;
            return embeddedBaseTypeface;
        }
    }

    private Typeface applyWeightToTypeface(Typeface base, int weight, boolean bold) {
        if (base == null) base = Typeface.DEFAULT;
        if (android.os.Build.VERSION.SDK_INT >= 28) {
            int resolved = bold ? Math.min(900, weight + 150) : weight;
            return Typeface.create(base, resolved, false);
        }
        return Typeface.create(base, (bold || weight >= 600) ? Typeface.BOLD : Typeface.NORMAL);
    }

    private Typeface resolveTypeface(boolean bold, boolean isTitleOrCard) {
        String fontStyle = libraryStore != null ? libraryStore.getFontStyle() : "embedded";
        String fontScope = libraryStore != null ? libraryStore.getFontScope() : "app";
        String fontFamily = libraryStore != null ? libraryStore.getFontFamily() : "system";
        String fontName = libraryStore != null ? libraryStore.getFontName() : "";
        int fontWeight = libraryStore != null ? Math.max(300, Math.min(700, libraryStore.getFontWeight())) : 500;
        boolean useForView = isTitleOrCard || !"titles".equals(fontScope);
        if (!useForView) {
            return applyWeightToTypeface(Typeface.DEFAULT, bold ? 700 : 400, bold);
        }
        Typeface base = null;
        if ("custom".equals(fontFamily) && !fontName.isEmpty()) {
            String sysName = fontName.startsWith("system:") ? fontName.substring(7).trim() : fontName.trim();
            if (!sysName.isEmpty()) {
                try {
                    base = Typeface.create(sysName, Typeface.NORMAL);
                } catch (Throwable ignored) {}
            }
        } else if ("serif".equals(fontFamily)) {
            base = Typeface.SERIF;
        } else if ("rounded".equals(fontFamily)) {
            base = Typeface.create("sans-serif-rounded", Typeface.NORMAL);
        } else if ("netflix".equals(fontFamily)) {
            base = resolveEmbeddedBaseTypeface();
            if (base == null) base = Typeface.create("sans-serif-medium", Typeface.NORMAL);
        } else if ("geometric".equals(fontFamily)) {
            base = Typeface.create("sans-serif-medium", Typeface.NORMAL);
        } else {
            if ("system".equals(fontStyle)) {
                return applyWeightToTypeface(Typeface.DEFAULT, fontWeight, bold);
            }
            if ("embedded".equals(fontStyle)) {
                base = resolveEmbeddedBaseTypeface();
            }
            if (base == null) base = Typeface.create("sans-serif-medium", Typeface.NORMAL);
        }
        return applyWeightToTypeface(base, fontWeight, bold);
    }

    private void applyTypographyToTree(View root) {
        if (root == null) return;
        if (root instanceof TextView) {
            TextView tv = (TextView) root;
            Object tag = tv.getTag();
            if ("skip_custom_font".equals(tag)) return;
            Typeface cur = tv.getTypeface();
            if (cur == Typeface.MONOSPACE) return;
            boolean bold = cur != null && cur.isBold();
            boolean isTitle = "title_font".equals(tag);
            tv.setTypeface(resolveTypeface(bold, isTitle));
            return;
        }
        if (root instanceof ViewGroup) {
            ViewGroup vg = (ViewGroup) root;
            for (int i = 0; i < vg.getChildCount(); i++) {
                applyTypographyToTree(vg.getChildAt(i));
            }
        }
    }

    private void refreshTypography() {
        if (headerTitle != null) headerTitle.setTypeface(resolveTypeface(true, true));
        renderBottomNav();
        renderActiveTab();
    }

    private TextView label(String text, int sp, boolean bold, int color) {
        TextView tv = new TextView(this);
        tv.setText(text);
        float scale = libraryStore != null ? Math.max(0.85f, Math.min(1.25f, libraryStore.getFontScale() / 100f)) : 1f;
        tv.setTextSize(sp * scale);
        tv.setTextColor(color);
        tv.setTypeface(resolveTypeface(bold, false));
        return tv;
    }

    private Button primaryRoundedButton(String text) {
        Button b = new Button(this);
        b.setText(text);
        b.setAllCaps(false);
        b.setTextSize(12f);
        b.setTypeface(resolveTypeface(true, false));
        b.setTextColor(onAccentColor);
        b.setIncludeFontPadding(false);
        b.setGravity(Gravity.CENTER);
        b.setMinHeight(0);
        b.setMinimumHeight(0);
        b.setMinWidth(0);
        b.setMinimumWidth(0);
        b.setSingleLine(true);
        b.setEllipsize(TextUtils.TruncateAt.END);
        b.setPadding(dp(14), dp(8), dp(14), dp(8));
        b.setBackground(pressable(roundedBg(accentColor, materialMode ? 999 : 12, 0, 0)));
        b.setStateListAnimator(null);
        return b;
    }

    private Button outlineButton(String text) {
        Button b = new Button(this);
        b.setText(text);
        b.setAllCaps(false);
        b.setTextSize(12f);
        b.setTypeface(resolveTypeface(false, false));
        b.setTextColor(textPrimary);
        b.setIncludeFontPadding(false);
        b.setGravity(Gravity.CENTER);
        b.setMinHeight(0);
        b.setMinimumHeight(0);
        b.setMinWidth(0);
        b.setMinimumWidth(0);
        b.setSingleLine(true);
        b.setEllipsize(TextUtils.TruncateAt.END);
        b.setPadding(dp(12), dp(8), dp(12), dp(8));
        b.setBackground(pressable(roundedBg(materialMode ? surface2Color : surfaceColor,
            materialMode ? 999 : 12, materialMode ? 0 : dividerColor, materialMode ? 0 : 1)));
        b.setStateListAnimator(null);
        return b;
    }

    private Button flatButton(String text, int color) {
        Button b = new Button(this);
        b.setText(text);
        b.setAllCaps(false);
        b.setTextColor(color);
        b.setIncludeFontPadding(false);
        b.setGravity(Gravity.CENTER);
        b.setMinHeight(0);
        b.setMinimumHeight(0);
        b.setMinWidth(0);
        b.setMinimumWidth(0);
        b.setPadding(dp(8), dp(4), dp(8), dp(4));
        b.setBackgroundColor(Color.TRANSPARENT);
        HostUiBridge.applyHostRipple(b);
        return b;
    }

    private GradientDrawable roundedBg(int fill, int radiusDp, int strokeColor, int strokeDp) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(fill);
        d.setCornerRadius(dp(radiusDp));
        if (strokeDp > 0 && strokeColor != 0) d.setStroke(dp(strokeDp), strokeColor);
        return d;
    }

    private LinearLayout.LayoutParams marginRight(int heightDp, int rightDp) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            heightDp > 0 ? dp(heightDp) : dp(34)
        );
        lp.setMargins(0, 0, dp(rightDp), 0);
        return lp;
    }

    private View spacer(int dpVal) {
        View v = new View(this);
        v.setLayoutParams(new LinearLayout.LayoutParams(1, dp(dpVal)));
        return v;
    }

    private View divider() {
        View v = new View(this);
        v.setBackgroundColor(dividerColor);
        v.setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 1));
        return v;
    }

    private View insetDivider(int startDp) {
        View v = new View(this);
        v.setBackgroundColor(dividerColor);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 1);
        lp.setMargins(dp(startDp), 0, 0, 0);
        v.setLayoutParams(lp);
        return v;
    }

    private int qualityRank(String q) {
        if ("4K".equals(q)) return 5;
        if ("1080p".equals(q)) return 4;
        if ("720p".equals(q)) return 3;
        if ("576p".equals(q) || "480p".equals(q)) return 2;
        if ("360p".equals(q)) return 1;
        return 0;
    }

    private double parseRating(String s) {
        try { return Double.parseDouble(s.replaceAll("[^0-9.]", "")); } catch (Throwable t) { return 0.0; }
    }

    private int parseYear(String s) {
        try {
            String digits = s.replaceAll("[^0-9]", "");
            return digits.length() >= 4 ? Integer.parseInt(digits.substring(0, 4)) : 0;
        } catch (Throwable t) { return 0; }
    }

    private String formatMs(long ms) {
        long sec = Math.max(0L, ms / 1000L);
        long h = sec / 3600L;
        long m = (sec % 3600L) / 60L;
        long s = sec % 60L;
        if (h > 0) return String.format(java.util.Locale.US, "%d:%02d:%02d", h, m, s);
        return String.format(java.util.Locale.US, "%d:%02d", m, s);
    }

    private void safeExec(Runnable task) {
        if (task == null || isFinishing() || isDestroyed() || executor.isShutdown()) return;
        try {
            executor.execute(task);
        } catch (Throwable ignored) {}
    }

    private void safeCatalogExec(Runnable task) {
        if (task == null || isFinishing() || isDestroyed() || catalogExecutor.isShutdown()) return;
        try {
            catalogExecutor.execute(task);
        } catch (Throwable ignored) {}
    }

    private void safeTapExec(Runnable task) {
        if (task == null || isFinishing() || isDestroyed() || tapExecutor.isShutdown()) return;
        try {
            tapExecutor.execute(task);
        } catch (Throwable ignored) {}
    }

    private void safeStreamExec(Runnable task) {
        if (task == null || isFinishing() || isDestroyed() || streamExecutor.isShutdown()) return;
        try {
            streamExecutor.execute(task);
        } catch (Throwable ignored) {}
    }

    private int dp(int value) {
        return Math.round(value * density);
    }

    /** Lightweight wrapping row layout so stream badges never clip on narrow phones. */
    private static final class BadgeWrapLayout extends ViewGroup {
        private final int hGap;
        private final int vGap;

        BadgeWrapLayout(Context ctx, int hGapPx, int vGapPx) {
            super(ctx);
            this.hGap = hGapPx;
            this.vGap = vGapPx;
        }

        @Override
        protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
            int maxW = MeasureSpec.getMode(widthMeasureSpec) == MeasureSpec.UNSPECIFIED
                ? Integer.MAX_VALUE : MeasureSpec.getSize(widthMeasureSpec);
            int innerMax = Math.max(0, maxW - getPaddingLeft() - getPaddingRight());
            int x = 0;
            int y = 0;
            int rowH = 0;
            int widest = 0;
            int childCount = getChildCount();
            for (int i = 0; i < childCount; i++) {
                View child = getChildAt(i);
                if (child.getVisibility() == GONE) continue;
                measureChild(child,
                    MeasureSpec.makeMeasureSpec(innerMax, innerMax == Integer.MAX_VALUE ? MeasureSpec.UNSPECIFIED : MeasureSpec.AT_MOST),
                    MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED));
                int cw = child.getMeasuredWidth();
                int ch = child.getMeasuredHeight();
                if (x > 0 && x + cw > innerMax) {
                    widest = Math.max(widest, x - hGap);
                    x = 0;
                    y += rowH + vGap;
                    rowH = 0;
                }
                x += cw + hGap;
                rowH = Math.max(rowH, ch);
            }
            if (x > 0) widest = Math.max(widest, x - hGap);
            int totalW = widest + getPaddingLeft() + getPaddingRight();
            int totalH = y + rowH + getPaddingTop() + getPaddingBottom();
            setMeasuredDimension(
                resolveSize(totalW, widthMeasureSpec),
                resolveSize(totalH, heightMeasureSpec)
            );
        }

        @Override
        protected void onLayout(boolean changed, int l, int t, int r, int b) {
            int innerMax = Math.max(0, (r - l) - getPaddingLeft() - getPaddingRight());
            int x = getPaddingLeft();
            int y = getPaddingTop();
            int rowH = 0;
            int childCount = getChildCount();
            for (int i = 0; i < childCount; i++) {
                View child = getChildAt(i);
                if (child.getVisibility() == GONE) continue;
                int cw = child.getMeasuredWidth();
                int ch = child.getMeasuredHeight();
                if (x > getPaddingLeft() && x + cw > getPaddingLeft() + innerMax) {
                    x = getPaddingLeft();
                    y += rowH + vGap;
                    rowH = 0;
                }
                child.layout(x, y, x + cw, y + ch);
                x += cw + hGap;
                rowH = Math.max(rowH, ch);
            }
        }
    }
}
