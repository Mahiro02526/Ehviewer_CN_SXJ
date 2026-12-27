/*
 * Copyright 2016 Hippo Seven
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package com.hippo.ehviewer.ui;

import static com.hippo.ehviewer.ui.scene.download.DownloadsScene.LOCAL_GALLERY_INFO_CHANGE;

import android.animation.Animator;
import android.animation.ObjectAnimator;
import android.animation.ValueAnimator;
import android.annotation.SuppressLint;
import android.app.Activity;
import android.content.ClipData;
import android.content.ContentResolver;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.content.res.Resources;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.StrictMode;
import android.text.TextUtils;
import android.util.Log;
import android.view.Display;
import android.view.InputDevice;
import android.view.KeyEvent;
import android.view.LayoutInflater;
import android.view.MotionEvent;
import android.view.View;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.webkit.MimeTypeMap;
import android.widget.CompoundButton;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.SeekBar;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.result.ActivityResult;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.widget.SwitchCompat;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.core.view.WindowInsetsControllerCompat;

import com.hippo.android.resource.AttrResources;
import com.hippo.content.FileProvider;
import com.hippo.ehviewer.AppConfig;
import com.hippo.ehviewer.R;
import com.hippo.ehviewer.Settings;
// [ENHANCEMENT] Pluggable Modern Reader seam (Vertical + Paged LTR/RTL/Dual-Page + HUD Jump + Bookmarks/Per-Gallery Prefs)
import com.hippo.ehviewer.enhancements.EnhancementSettings;
import com.hippo.ehviewer.enhancements.download.FolderSyncMetadataParser;
import com.hippo.ehviewer.enhancements.reader.GalleryMediaSaver;
import com.hippo.ehviewer.enhancements.reader.GalleryReaderPreferencesStore;
import com.hippo.ehviewer.enhancements.reader.LegacyGlReaderHost;
import com.hippo.ehviewer.enhancements.reader.PagedModernReaderHost;
import com.hippo.ehviewer.enhancements.reader.ReaderBookmarksDialog;
import com.hippo.ehviewer.enhancements.reader.ReaderHost;
import com.hippo.ehviewer.enhancements.reader.ReaderJumpDialog;
import com.hippo.ehviewer.enhancements.reader.WebtoonModernReaderHost;
import com.hippo.ehviewer.enhancements.search.ReadProgressBadgeCache;
import com.hippo.ehviewer.enhancements.source.nhentai.NhentaiGalleryDetail;
import com.hippo.ehviewer.enhancements.source.nhentai.NhentaiGalleryProvider;
import com.hippo.ehviewer.enhancements.source.nhentai.NhentaiParser;
import com.hippo.ehviewer.enhancements.ui.PredictiveBackBridge;
import com.hippo.ehviewer.client.data.GalleryInfo;
import com.hippo.ehviewer.event.GalleryActivityEvent;
import com.hippo.ehviewer.gallery.ArchiveGalleryProvider;
import com.hippo.ehviewer.gallery.DirGalleryProvider;
import com.hippo.ehviewer.gallery.EhGalleryProvider;
import com.hippo.ehviewer.gallery.GalleryProvider2;
import com.hippo.ehviewer.spider.SpiderQueen;
import com.hippo.ehviewer.widget.GalleryGuideView;
import com.hippo.ehviewer.widget.GalleryHeader;
import com.hippo.ehviewer.widget.ReversibleSeekBar;
import com.hippo.lib.glgallery.GalleryProvider;
import com.hippo.lib.glgallery.GalleryView;
import com.hippo.lib.glgallery.SimpleAdapter;
import com.hippo.lib.glview.view.GLRootView;
import com.hippo.unifile.UniFile;
import com.hippo.ehviewer.util.ReadingRefreshRate;
import com.hippo.util.ExceptionUtils;
import com.hippo.util.IoThreadPoolExecutor;
import com.hippo.util.SystemUiHelper;
import com.hippo.widget.ColorView;
import com.hippo.widget.ProgressView;
import com.hippo.lib.yorozuya.AnimationUtils;
import com.hippo.lib.yorozuya.ConcurrentPool;
import com.hippo.lib.yorozuya.IOUtils;
import com.hippo.lib.yorozuya.MathUtils;
import com.hippo.lib.yorozuya.ResourcesUtils;
import com.hippo.lib.yorozuya.SimpleAnimatorListener;
import com.hippo.lib.yorozuya.SimpleHandler;
import com.hippo.lib.yorozuya.ViewUtils;

import org.greenrobot.eventbus.EventBus;
import org.greenrobot.eventbus.Subscribe;
import org.greenrobot.eventbus.ThreadMode;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

import javax.microedition.khronos.egl.EGL10;
import javax.microedition.khronos.egl.EGLContext;
import javax.microedition.khronos.egl.EGLDisplay;

public class GalleryActivity extends EhActivity implements SeekBar.OnSeekBarChangeListener, GalleryView.Listener {

    public static final String ACTION_DIR = "dir";
    public static final String ACTION_EH = "eh";
    public static final String ACTION_NHENTAI = "nhentai";

    public static final String KEY_ACTION = "action";
    public static final String KEY_FILENAME = "filename";
    public static final String KEY_URI = "uri";
    public static final String KEY_GALLERY_INFO = "gallery_info";
    public static final String KEY_NHENTAI_DETAIL_JSON = "nhentai_detail_json";
    public static final String DATA_IN_EVENT = "data_in_event";
    public static final String KEY_PAGE = "page";
    public static final String KEY_CURRENT_INDEX = "current_index";

    private static final long SLIDER_ANIMATION_DURING = 150;
    private static final long HIDE_SLIDER_DELAY = 3000;

    private static final int WRITE_REQUEST_CODE = 43;

    private String mAction;
    private String mFilename;
    private Uri mUri;
    private GalleryInfo mGalleryInfo;
    private String mNhentaiDetailJson;
    private int mPage;
    private String mCacheFileName;

    @Nullable
    private GLRootView mGLRootView;
    @Nullable
    private GalleryView mGalleryView;
    @Nullable
    private GalleryProvider2 mGalleryProvider;
    @Nullable
    private GalleryAdapter mGalleryAdapter;
    // [ENHANCEMENT] Pluggable reader host (Modern Vertical Webtoon or Legacy GL)
    @Nullable
    private ReaderHost mReaderHost;

    @Nullable
    private SystemUiHelper mSystemUiHelper;
    private boolean mShowSystemUi;

    @Nullable
    private ColorView mMaskView;
    @Nullable
    private View mClock;
    @Nullable
    private TextView mProgress;
    @Nullable
    private View mBattery;
    @Nullable
    private View mSeekBarPanel;
    @Nullable
    private ImageView mAutoTransferPanel;
    @Nullable
    private ImageView mBookmarkButton;
    @Nullable
    private TextView mRetryFailedPill;
    @Nullable
    private TextView mLeftText;
    @Nullable
    private TextView mRightText;
    @Nullable
    private ReversibleSeekBar mSeekBar;
    @Nullable
    private View mOriginSaveLoading;
    @Nullable
    private ProgressView mOriginSaveProgress;
    @Nullable
    private SpiderQueen.OriginSaveControl mOriginSaveControl;

    private ObjectAnimator mSeekBarPanelAnimator;
    private ObjectAnimator mAutoTransferAnimator;
    private ObjectAnimator mBookmarkAnimator;

    private int mLayoutMode;
    private int mSize;
    private int mCurrentIndex;

    private boolean canFinish = false;
    private boolean autoTransferring = false;

    private final ConcurrentPool<NotifyTask> mNotifyTaskPool = new ConcurrentPool<>(3);

    private ScheduledExecutorService transferService = Executors.newSingleThreadScheduledExecutor();
    private final Handler transHandle = new Handler(Looper.getMainLooper());

    private final ValueAnimator.AnimatorUpdateListener mUpdateSliderListener = new ValueAnimator.AnimatorUpdateListener() {
        @Override
        public void onAnimationUpdate(ValueAnimator animation) {
            if (null != mSeekBarPanel) {
                mSeekBarPanel.requestLayout();
            }
            if (null != mAutoTransferPanel) {
                mAutoTransferPanel.requestLayout();
            }
            if (null != mBookmarkButton) {
                mBookmarkButton.requestLayout();
            }
        }
    };

    private final SimpleAnimatorListener mShowSliderListener = new SimpleAnimatorListener() {
        @Override
        public void onAnimationEnd(Animator animation) {
            mSeekBarPanelAnimator = null;
            mAutoTransferAnimator = null;
            mBookmarkAnimator = null;
        }
    };

    private final SimpleAnimatorListener mHideSliderListener = new SimpleAnimatorListener() {
        @Override
        public void onAnimationEnd(Animator animation) {
            mSeekBarPanelAnimator = null;
            if (mSeekBarPanel != null) {
                mSeekBarPanel.setVisibility(View.INVISIBLE);
            }
            mAutoTransferAnimator = null;
            if (mAutoTransferPanel != null) {
                mAutoTransferPanel.setVisibility(View.INVISIBLE);
            }
            mBookmarkAnimator = null;
            if (mBookmarkButton != null) {
                mBookmarkButton.setVisibility(View.INVISIBLE);
            }
        }
    };

    private final Runnable mHideSliderRunnable = new Runnable() {
        @Override
        public void run() {
            if (mSeekBarPanel != null) {
                hideSlider(mSeekBarPanel, mSeekBarPanelAnimator);
                hideSlider(mAutoTransferPanel, mAutoTransferAnimator);
                if (mBookmarkButton != null && getCurrentGid() > 0L) {
                    hideSlider(mBookmarkButton, mBookmarkAnimator);
                }
            }
        }
    };

    @Override
    protected int getThemeResId(int theme) {
        switch (theme) {
            case Settings.THEME_LIGHT:
            default:
                return R.style.AppTheme_Gallery;
            case Settings.THEME_DARK:
                return R.style.AppTheme_Gallery_Dark;
            case Settings.THEME_BLACK:
                return R.style.AppTheme_Gallery_Black;
        }
    }

    private void buildProvider() {
        if (mGalleryProvider != null) {
            return;
        }

        if (ACTION_DIR.equals(mAction)) {
            if (mFilename != null) {
                // [ENHANCEMENT] Support zero-copy local-dir: URIs (both filesystem and SAF trees)
                if (FolderSyncMetadataParser.isSyncedLocalDir(mFilename)) {
                    UniFile syncedDir = FolderSyncMetadataParser.resolveSyncUniFile(this, mFilename);
                    if (syncedDir != null) {
                        mGalleryProvider = new DirGalleryProvider(syncedDir);
                    }
                } else {
                    mGalleryProvider = new DirGalleryProvider(UniFile.fromFile(new File(mFilename)));
                }
            }
        } else if (ACTION_EH.equals(mAction)) {
            if (mGalleryInfo != null) {
                mGalleryProvider = new EhGalleryProvider(this, mGalleryInfo);
            }
        } else if (ACTION_NHENTAI.equals(mAction)) {
            // [ENHANCEMENT] nhentai.net reader provider
            if (mNhentaiDetailJson != null && !mNhentaiDetailJson.isEmpty()) {
                try {
                    NhentaiGalleryDetail detail = NhentaiParser.deserializeDetail(mNhentaiDetailJson);
                    mGalleryProvider = new NhentaiGalleryProvider(this, detail, Math.max(mPage, 0));
                } catch (Throwable ignored) {
                }
            }
        } else if (Intent.ACTION_VIEW.equals(mAction)) {
            // [ENHANCEMENT] Support zero-copy local-archive: URIs (both filesystem and SAF trees)
            if (FolderSyncMetadataParser.isSyncedLocalArchive(mFilename)) {
                UniFile syncedArchive = FolderSyncMetadataParser.resolveSyncUniFile(this, mFilename);
                if (syncedArchive != null) {
                    mGalleryProvider = new ArchiveGalleryProvider(syncedArchive);
                }
            } else if (mUri != null) {
                // Only support zip now
                mGalleryProvider = new ArchiveGalleryProvider(this, mUri);
            }
        }
    }

    /**
     * eventbus 通知，用于修复跳转奔溃的问题
     *
     * @param event 通知数据对象
     */
    @Subscribe(threadMode = ThreadMode.MAIN, sticky = true)
    public void onGalleryActivityEvent(GalleryActivityEvent event) {
        if (mGalleryProvider != null) {
            return;
        }
        mGalleryInfo = event.galleryInfo;
        mPage = event.pagePosition;
        buildProvider();
        onCreateView(null);
    }

    private void onInit() {
        Intent intent = getIntent();
        if (intent == null) {
            canFinish = true;
            return;
        }

        mAction = intent.getAction();
        mFilename = intent.getStringExtra(KEY_FILENAME);
        mUri = intent.getData();
        mGalleryInfo = intent.getParcelableExtra(KEY_GALLERY_INFO);
        mNhentaiDetailJson = intent.getStringExtra(KEY_NHENTAI_DETAIL_JSON);
        boolean onEvent = intent.getBooleanExtra(DATA_IN_EVENT, false);
        if (!onEvent) {
            canFinish = true;
        }
        mPage = intent.getIntExtra(KEY_PAGE, -1);
        buildProvider();
    }

    private void onRestore(@NonNull Bundle savedInstanceState) {
        mAction = savedInstanceState.getString(KEY_ACTION);
        mFilename = savedInstanceState.getString(KEY_FILENAME);
        mUri = savedInstanceState.getParcelable(KEY_URI);
        mGalleryInfo = savedInstanceState.getParcelable(KEY_GALLERY_INFO);
        mNhentaiDetailJson = savedInstanceState.getString(KEY_NHENTAI_DETAIL_JSON);
        mPage = savedInstanceState.getInt(KEY_PAGE, -1);
        mCurrentIndex = savedInstanceState.getInt(KEY_CURRENT_INDEX);
        buildProvider();
    }

    @Override
    protected void onSaveInstanceState(@NonNull Bundle outState) {
        super.onSaveInstanceState(outState);
        outState.putString(KEY_ACTION, mAction);
        outState.putString(KEY_FILENAME, mFilename);
        outState.putParcelable(KEY_URI, mUri);
        if (mGalleryInfo != null) {
            outState.putParcelable(KEY_GALLERY_INFO, mGalleryInfo);
        }
        if (mNhentaiDetailJson != null) {
            outState.putString(KEY_NHENTAI_DETAIL_JSON, mNhentaiDetailJson);
        }
        outState.putInt(KEY_PAGE, mPage);
        outState.putInt(KEY_CURRENT_INDEX, mCurrentIndex);
    }

    @Override
    @SuppressWarnings({"WrongConstant"})
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        if (Settings.getReadingFullscreen()) {
            Window w = getWindow();
            w.setFlags(WindowManager.LayoutParams.FLAG_TRANSLUCENT_NAVIGATION, WindowManager.LayoutParams.FLAG_TRANSLUCENT_NAVIGATION);
            w.setFlags(WindowManager.LayoutParams.FLAG_TRANSLUCENT_STATUS, WindowManager.LayoutParams.FLAG_TRANSLUCENT_STATUS);
        }
        super.onCreate(savedInstanceState);
        StrictMode.VmPolicy.Builder builder = new StrictMode.VmPolicy.Builder();
        StrictMode.setVmPolicy(builder.build());
        builder.detectFileUriExposure();

        if (savedInstanceState == null) {
            onInit();
        } else {
            onRestore(savedInstanceState);
        }
        onCreateView(savedInstanceState);
        // [ENHANCEMENT] Register OnBackPressedCallback for Android 13+ Predictive Back
        PredictiveBackBridge.register(this, () -> {
            handleGalleryBackPressed();
            return kotlin.Unit.INSTANCE;
        });
        //注册事件
        EventBus.getDefault().register(this);
    }

    private void onCreateView(@Nullable Bundle savedInstanceState) {
        if (mGalleryProvider == null) {
            if (!canFinish) {
                return;
            }
            finish();
            return;
        }
        mGalleryProvider.start();

        // Get start page
        int startPage;
        if (savedInstanceState == null) {
            startPage = mPage >= 0 ? mPage : mGalleryProvider.getStartPage();
        } else {
            startPage = mCurrentIndex;
        }

        // [ENHANCEMENT] Route all reading modes to Modern Multi-GIF Reader when enabled, honoring per-gallery direction override
        int readingDirection = GalleryReaderPreferencesStore.getEffectiveReadingDirection(
                this, getCurrentGid(), Settings.getReadingDirection());
        boolean useModernEngine = EnhancementSettings.isModernReaderEnabled(this);

        if (!useModernEngine && !isEglAvailable()) {
            mGalleryProvider.stop();
            showGlFallbackView();
            return;
        }

        setContentView(R.layout.activity_gallery);
        Resources resources = getResources();
        int pagerInterval = Settings.getShowPageInterval()
                ? resources.getDimensionPixelOffset(R.dimen.gallery_pager_interval) : 0;
        int scrollInterval = Settings.getShowPageInterval()
                ? resources.getDimensionPixelOffset(R.dimen.gallery_scroll_interval) : 0;

        if (useModernEngine) {
            View glRoot = ViewUtils.$$(this, R.id.gl_root_view);
            glRoot.setVisibility(View.GONE);
            FrameLayout modernContainer = (FrameLayout) ViewUtils.$$(this, R.id.enh_reader_container);
            WebtoonModernReaderHost.Callbacks modernCallbacks = new WebtoonModernReaderHost.Callbacks() {
                @Override
                public void onUpdateSize(int size) {
                    NotifyTask task = mNotifyTaskPool.pop();
                    if (task == null) {
                        task = new NotifyTask();
                    }
                    task.setData(NotifyTask.KEY_SIZE, size);
                    SimpleHandler.getInstance().post(task);
                }

                @Override
                public void onUpdateCurrentIndex(int index) {
                    GalleryActivity.this.onUpdateCurrentIndex(index);
                }

                @Override
                public void onTapSliderArea() {
                    GalleryActivity.this.onTapSliderArea();
                }

                @Override
                public void onTapMenuArea() {
                    GalleryActivity.this.onTapMenuArea();
                }

                @Override
                public void onLongPressPage(int index) {
                    GalleryActivity.this.onLongPressPage(index);
                }

                @Override
                public void onAutoTransferDone() {
                    GalleryActivity.this.onAutoTransferDone();
                }

                @Override
                public void onRequestEngineSwitch(int newLayoutMode) {
                    recreate();
                }

                @Override
                public void onFailedPagesCountChanged(int failedCount) {
                    SimpleHandler.getInstance().post(() -> updateRetryFailedPill(failedCount));
                }

                @Override
                public void onSmoothAutoScrollStateChanged(boolean active) {
                    SimpleHandler.getInstance().post(() -> {
                        autoTransferring = active;
                        if (mAutoTransferPanel != null) {
                            mAutoTransferPanel.setImageResource(
                                    active ? R.drawable.ic_pause_circle : R.drawable.ic_start_play_24);
                        }
                    });
                }
            };
            if (readingDirection == GalleryView.LAYOUT_TOP_TO_BOTTOM) {
                mReaderHost = new WebtoonModernReaderHost(
                        this,
                        modernContainer,
                        mGalleryProvider,
                        startPage,
                        scrollInterval,
                        modernCallbacks
                );
            } else {
                mReaderHost = new PagedModernReaderHost(
                        this,
                        modernContainer,
                        mGalleryProvider,
                        readingDirection,
                        startPage,
                        pagerInterval,
                        EnhancementSettings.isDualPageActiveForOrientation(this),
                        EnhancementSettings.isDualPageCoverOffset(this),
                        modernCallbacks
                );
            }
            modernContainer.setOnGenericMotionListener((v, ev) ->
                    mReaderHost != null && mReaderHost.onGenericMotion(ev));
        } else {
            mGLRootView = (GLRootView) ViewUtils.$$(this, R.id.gl_root_view);
            mGalleryAdapter = new GalleryAdapter(mGLRootView, mGalleryProvider);
            mGalleryView = new GalleryView.Builder(this, mGalleryAdapter).setListener(this).setLayoutMode(readingDirection).setScaleMode(Settings.getPageScaling()).setStartPosition(Settings.getStartPosition()).setStartPage(startPage).setBackgroundColor(AttrResources.getAttrColor(this, android.R.attr.colorBackground)).setEdgeColor(AttrResources.getAttrColor(this, R.attr.colorEdgeEffect) & 0xffffff | 0x33000000).setPagerInterval(pagerInterval).setScrollInterval(scrollInterval).setPageMinHeight(resources.getDimensionPixelOffset(R.dimen.gallery_page_min_height)).setPageInfoInterval(resources.getDimensionPixelOffset(R.dimen.gallery_page_info_interval)).setProgressColor(ResourcesUtils.getAttrColor(this, androidx.appcompat.R.attr.colorPrimary)).setProgressSize(resources.getDimensionPixelOffset(R.dimen.gallery_progress_size)).setPageTextColor(AttrResources.getAttrColor(this, android.R.attr.textColorSecondary)).setPageTextSize(resources.getDimensionPixelOffset(R.dimen.gallery_page_text_size)).setPageTextTypeface(Typeface.DEFAULT).setErrorTextColor(resources.getColor(R.color.red_500, null)).setErrorTextSize(resources.getDimensionPixelOffset(R.dimen.gallery_error_text_size)).setDefaultErrorString(resources.getString(R.string.error_unknown)).setEmptyString(resources.getString(R.string.error_empty)).build();
            mGLRootView.setContentPane(mGalleryView);
            mGLRootView.setOnGenericMotionListener(this::onGenericMotion);
            mGalleryProvider.setListener(mGalleryAdapter);
            mGalleryProvider.setGLRoot(mGLRootView);
            mReaderHost = new LegacyGlReaderHost(
                    mGLRootView,
                    mGalleryView,
                    event -> onGenericMotion(mGLRootView, event),
                    () -> {
                        recreate();
                        return kotlin.Unit.INSTANCE;
                    },
                    () -> EnhancementSettings.isModernReaderEnabled(GalleryActivity.this),
                    () -> kotlin.Unit.INSTANCE
            );
        }

        // System UI helper
        if (Settings.getReadingFullscreen()) {
            Window w = getWindow();
            w.setFlags(WindowManager.LayoutParams.FLAG_TRANSLUCENT_NAVIGATION, WindowManager.LayoutParams.FLAG_TRANSLUCENT_NAVIGATION);
            w.setFlags(WindowManager.LayoutParams.FLAG_TRANSLUCENT_STATUS, WindowManager.LayoutParams.FLAG_TRANSLUCENT_STATUS);
            mSystemUiHelper = new SystemUiHelper(this, SystemUiHelper.LEVEL_IMMERSIVE, SystemUiHelper.FLAG_LAYOUT_IN_SCREEN_OLDER_DEVICES | SystemUiHelper.FLAG_IMMERSIVE_STICKY);
            mSystemUiHelper.hide();
            mShowSystemUi = false;
        }

        mMaskView = (ColorView) ViewUtils.$$(this, R.id.mask);
        mOriginSaveLoading = ViewUtils.$$(this, R.id.origin_save_loading);
        mOriginSaveProgress = (ProgressView) ViewUtils.$$(this, R.id.origin_save_progress);
        mOriginSaveLoading.setOnTouchListener((v, event) -> true);
        mOriginSaveLoading.setOnGenericMotionListener((v, event) -> true);
        ViewUtils.$$(this, R.id.origin_save_cancel).setOnClickListener(v -> cancelOriginSave());
        mClock = ViewUtils.$$(this, R.id.clock);
        mProgress = (TextView) ViewUtils.$$(this, R.id.progress);
        mBattery = ViewUtils.$$(this, R.id.battery);
        mClock.setVisibility(Settings.getShowClock() ? View.VISIBLE : View.GONE);
        mProgress.setVisibility(Settings.getShowProgress() ? View.VISIBLE : View.GONE);
        mBattery.setVisibility(Settings.getShowBattery() ? View.VISIBLE : View.GONE);

        mSeekBarPanel = ViewUtils.$$(this, R.id.seek_bar_panel);
        mAutoTransferPanel = (ImageView) ViewUtils.$$(this, R.id.auto_transfer);
        mBookmarkButton = findViewById(R.id.enh_bookmark_button);
        mRetryFailedPill = findViewById(R.id.enh_retry_failed_pill);
        mLeftText = (TextView) ViewUtils.$$(mSeekBarPanel, R.id.left);
        mRightText = (TextView) ViewUtils.$$(mSeekBarPanel, R.id.right);
        mSeekBar = (ReversibleSeekBar) ViewUtils.$$(mSeekBarPanel, R.id.seek_bar);
        mSeekBar.setOnSeekBarChangeListener(this);
        mAutoTransferPanel.setOnClickListener(this::autoRead);
        // [ENHANCEMENT] Page bookmark toggle (tap) / bookmark list (long-press) & batch retry pill
        if (mBookmarkButton != null) {
            if (getCurrentGid() <= 0L) {
                mBookmarkButton.setVisibility(View.GONE);
            } else {
                mBookmarkButton.setOnClickListener(v -> toggleCurrentPageBookmark());
                mBookmarkButton.setOnLongClickListener(v -> {
                    openBookmarksDialog();
                    return true;
                });
            }
        }
        if (mRetryFailedPill != null) {
            mRetryFailedPill.setOnClickListener(v -> retryAllFailedPagesWithFeedback());
        }
        // [ENHANCEMENT] Tap progress badge or SeekBar endpoints to jump directly by page number
        mProgress.setOnClickListener(v -> openReaderJumpDialog());
        mLeftText.setOnClickListener(v -> openReaderJumpDialog());
        mRightText.setOnClickListener(v -> openReaderJumpDialog());

        mSize = mGalleryProvider.size();
        mCurrentIndex = startPage;
        if (mReaderHost != null) {
            mLayoutMode = mReaderHost.getLayoutMode();
        }
        updateSlider();
        updateProgress();
        updateBookmarkIcon();
        updateRetryFailedPill(mReaderHost != null ? mReaderHost.getFailedPageCount() : 0);

        // Update keep screen on
        if (Settings.getKeepScreenOn()) {
            getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        } else {
            getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        }

        applyReadingRefreshRate();

        // Orientation
        int orientation;
        switch (Settings.getScreenRotation()) {
            default:
            case 0:
                orientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED;
                break;
            case 1:
                orientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT;
                break;
            case 2:
                orientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE;
                break;
            case 3:
                orientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR;
                break;
        }
        setRequestedOrientation(orientation);

        // Screen lightness
        setScreenLightness(Settings.getCustomScreenLightness(), Settings.getScreenLightness());

        // Cutout
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            getWindow().getAttributes().layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;

            GalleryHeader galleryHeader = findViewById(R.id.gallery_header);
            galleryHeader.setOnApplyWindowInsetsListener((v, insets) -> {
                galleryHeader.setDisplayCutout(insets.getDisplayCutout());
                return insets;
            });
        }

        if (Settings.getGuideGallery()) {
            FrameLayout mainLayout = (FrameLayout) ViewUtils.$$(this, R.id.main);
            mainLayout.addView(new GalleryGuideView(this));
        }
    }

    /**
     * 只确认系统能拿到默认 EGL display。
     * 不能在主线程调用 eglInitialize 或 eglTerminate：EGL_DEFAULT_DISPLAY 是进程级的，
     * eglTerminate 会把 GL 线程正在使用的 display 拆掉，随后 eglChooseConfig 返回 0x3001。
     */
    private boolean isEglAvailable() {
        try {
            EGL10 egl = (EGL10) EGLContext.getEGL();
            EGLDisplay display = egl.eglGetDisplay(EGL10.EGL_DEFAULT_DISPLAY);
            return display != null && display != EGL10.EGL_NO_DISPLAY;
        } catch (Throwable e) {
            return false;
        }
    }

    private void showGlFallbackView() {
        setContentView(R.layout.activity_gallery_fallback);
        View close = ViewUtils.$$(this, R.id.gl_fallback_close);
        close.setOnClickListener(v -> finish());
        Log.w("GalleryActivity", "EGL init failed, switch to non-GL fallback page");
        Toast.makeText(this, R.string.gallery_gl_fallback_toast, Toast.LENGTH_LONG).show();
    }

    @Override
    protected void onDestroy() {
        if (transferService != null && !transferService.isShutdown()) {
            transferService.shutdown();
            transferService = null;
        }
        if (mReaderHost != null) {
            mReaderHost.onDestroy();
            mReaderHost = null;
        }
        mGLRootView = null;
        mGalleryView = null;
        if (mGalleryAdapter != null) {
            mGalleryAdapter.clearUploader();
            mGalleryAdapter = null;
        }
        if (mGalleryProvider != null) {
            mGalleryProvider.setListener(null);
            mGalleryProvider.stop();
            mGalleryProvider = null;
        }

        mMaskView = null;
        mOriginSaveLoading = null;
        mOriginSaveProgress = null;
        mOriginSaveControl = null;
        mClock = null;
        mProgress = null;
        mBattery = null;
        mSeekBarPanel = null;
        mAutoTransferPanel = null;
        mBookmarkButton = null;
        mRetryFailedPill = null;
        mLeftText = null;
        mRightText = null;
        mSeekBar = null;

        if (transferService != null && !transferService.isShutdown()) {
            transferService.shutdown();
            transferService = null;
        }

        super.onDestroy();
        SimpleHandler.getInstance().removeCallbacks(mHideSliderRunnable);
        //销毁事件
        EventBus.getDefault().unregister(this);
    }

    private void handleGalleryBackPressed() {
        if (isOriginSaveLoading()) {
            return;
        }
        Intent intent = new Intent();
        intent.putExtra("info", mGalleryInfo);
        setResult(LOCAL_GALLERY_INFO_CHANGE, intent);
        finish();
    }

    @Override
    public void onBackPressed() {
        handleGalleryBackPressed();
    }

    @Override
    protected void onPause() {
        super.onPause();

        if (mReaderHost != null) {
            mReaderHost.onPause();
        }
    }

    @Override
    protected void onResume() {
        super.onResume();

        applyReadingRefreshRate();
        if (mReaderHost != null) {
            mReaderHost.onResume();
        }
    }

    @Override
    public void onTrimMemory(int level) {
        super.onTrimMemory(level);
        if (mReaderHost != null) {
            mReaderHost.onTrimMemory(level);
        }
    }

    // [ENHANCEMENT] Live-update Auto-Landscape Dual-Page mode on orientation change
    @Override
    public void onConfigurationChanged(@NonNull android.content.res.Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        if (mReaderHost != null) {
            mReaderHost.setDualPageConfig(
                    EnhancementSettings.isDualPageActiveForOrientation(this),
                    EnhancementSettings.isDualPageCoverOffset(this)
            );
        }
    }

    // [ENHANCEMENT] Current gallery ID helper for per-gallery preferences and page bookmarks
    private long getCurrentGid() {
        return mGalleryInfo != null ? mGalleryInfo.gid : -1L;
    }

    private void updateBookmarkIcon() {
        if (mBookmarkButton == null) {
            return;
        }
        long gid = getCurrentGid();
        if (gid <= 0L) {
            mBookmarkButton.setVisibility(View.GONE);
            return;
        }
        boolean bookmarked = GalleryReaderPreferencesStore.isBookmarked(this, gid, mCurrentIndex);
        mBookmarkButton.setImageResource(
                bookmarked ? R.drawable.enh_ic_bookmark_filled_24 : R.drawable.enh_ic_bookmark_border_24);
    }

    private void togglePageBookmark(int pageIndex) {
        long gid = getCurrentGid();
        if (gid <= 0L || pageIndex < 0) {
            return;
        }
        boolean added = GalleryReaderPreferencesStore.toggleBookmark(this, gid, pageIndex);
        updateBookmarkIcon();
        Toast.makeText(
                this,
                getString(added ? R.string.enh_bookmark_added_toast : R.string.enh_bookmark_removed_toast, pageIndex + 1),
                Toast.LENGTH_SHORT
        ).show();
    }

    private void toggleCurrentPageBookmark() {
        togglePageBookmark(mCurrentIndex);
        if (mSeekBarPanel != null && mSeekBarPanel.getVisibility() == View.VISIBLE) {
            SimpleHandler.getInstance().removeCallbacks(mHideSliderRunnable);
            SimpleHandler.getInstance().postDelayed(mHideSliderRunnable, HIDE_SLIDER_DELAY);
        }
    }

    private void openBookmarksDialog() {
        long gid = getCurrentGid();
        if (gid <= 0L || mReaderHost == null) {
            return;
        }
        SimpleHandler.getInstance().removeCallbacks(mHideSliderRunnable);
        ReaderBookmarksDialog.show(
                this,
                gid,
                mCurrentIndex,
                mSize,
                targetIndex -> {
                    if (mReaderHost != null) {
                        mReaderHost.setCurrentPage(targetIndex);
                    }
                    return kotlin.Unit.INSTANCE;
                },
                () -> {
                    updateBookmarkIcon();
                    return kotlin.Unit.INSTANCE;
                },
                () -> {
                    if (mSeekBarPanel != null && mSeekBarPanel.getVisibility() == View.VISIBLE) {
                        SimpleHandler.getInstance().postDelayed(mHideSliderRunnable, HIDE_SLIDER_DELAY);
                    }
                    return kotlin.Unit.INSTANCE;
                }
        );
    }

    private void updateRetryFailedPill(int failedCount) {
        if (mRetryFailedPill == null || isFinishing() || isDestroyed()) {
            return;
        }
        if (failedCount > 0) {
            mRetryFailedPill.setText(getString(R.string.enh_reader_retry_failed_pill, failedCount));
            mRetryFailedPill.setVisibility(View.VISIBLE);
        } else {
            mRetryFailedPill.setVisibility(View.GONE);
        }
    }

    private void retryAllFailedPagesWithFeedback() {
        if (mReaderHost == null) {
            return;
        }
        int count = mReaderHost.retryAllFailedPages();
        if (count > 0) {
            Toast.makeText(
                    this,
                    getString(R.string.enh_reader_retrying_failed_toast, count),
                    Toast.LENGTH_SHORT
            ).show();
        } else {
            Toast.makeText(this, R.string.enh_reader_no_failed_toast, Toast.LENGTH_SHORT).show();
        }
        updateRetryFailedPill(mReaderHost.getFailedPageCount());
    }

    // [ENHANCEMENT] Direct numeric page-jump dialog from Reader HUD
    private void openReaderJumpDialog() {
        if (mSize <= 0 || mReaderHost == null) {
            return;
        }
        SimpleHandler.getInstance().removeCallbacks(mHideSliderRunnable);
        long gid = getCurrentGid();
        int bookmarksCount = gid > 0L ? GalleryReaderPreferencesStore.getBookmarks(this, gid).size() : 0;
        ReaderJumpDialog.show(
                this,
                mSize,
                mCurrentIndex,
                targetIndex -> {
                    if (mReaderHost != null) {
                        mReaderHost.setCurrentPage(targetIndex);
                    }
                    return kotlin.Unit.INSTANCE;
                },
                () -> {
                    if (mSeekBarPanel != null && mSeekBarPanel.getVisibility() == View.VISIBLE) {
                        SimpleHandler.getInstance().postDelayed(mHideSliderRunnable, HIDE_SLIDER_DELAY);
                    }
                    return kotlin.Unit.INSTANCE;
                },
                bookmarksCount,
                gid > 0L ? () -> {
                    openBookmarksDialog();
                    return kotlin.Unit.INSTANCE;
                } : null
        );
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);

        SimpleHandler.getInstance().postDelayed(() -> {
            if (hasFocus && mSystemUiHelper != null) {
                if (mShowSystemUi) {
                    mSystemUiHelper.show();
                } else {
                    mSystemUiHelper.hide();
                }
            }
        }, 300);
    }

    @Override
    public boolean onKeyDown(int keyCode, KeyEvent event) {
        if (isOriginSaveLoading()) {
            return true;
        }
        if (mReaderHost == null) {
            return super.onKeyDown(keyCode, event);
        }
        boolean unReverse = !Settings.getReverseVolumePage();
        // Check volume
        if (Settings.getVolumePage()) {
            if (keyCode == KeyEvent.KEYCODE_VOLUME_UP) {
                if (mLayoutMode == GalleryView.LAYOUT_RIGHT_TO_LEFT && unReverse) {
                    mReaderHost.pageRight();
                } else {
                    mReaderHost.pageLeft();
                }
                return true;
            } else if (keyCode == KeyEvent.KEYCODE_VOLUME_DOWN) {
                if (mLayoutMode == GalleryView.LAYOUT_RIGHT_TO_LEFT && unReverse) {
                    mReaderHost.pageLeft();
                } else {
                    mReaderHost.pageRight();
                }
                return true;
            }
        }

        // Check keyboard and Dpad
        switch (keyCode) {
            case KeyEvent.KEYCODE_PAGE_UP:
            case KeyEvent.KEYCODE_DPAD_UP:
                if (mLayoutMode == GalleryView.LAYOUT_RIGHT_TO_LEFT) {
                    mReaderHost.pageRight();
                } else {
                    mReaderHost.pageLeft();
                }
                return true;
            case KeyEvent.KEYCODE_DPAD_LEFT:
                mReaderHost.pageLeft();
                return true;
            case KeyEvent.KEYCODE_PAGE_DOWN:
            case KeyEvent.KEYCODE_DPAD_DOWN:
                if (mLayoutMode == GalleryView.LAYOUT_RIGHT_TO_LEFT) {
                    mReaderHost.pageLeft();
                } else {
                    mReaderHost.pageRight();
                }
                return true;
            case KeyEvent.KEYCODE_DPAD_RIGHT:
                mReaderHost.pageRight();
                return true;
            case KeyEvent.KEYCODE_DPAD_CENTER:
            case KeyEvent.KEYCODE_SPACE:
            case KeyEvent.KEYCODE_MENU:
                onTapMenuArea();
                return true;
        }

        return super.onKeyDown(keyCode, event);
    }


    @Override
    public boolean onKeyUp(int keyCode, KeyEvent event) {
        if (isOriginSaveLoading()) {
            return true;
        }
        // Check volume
        if (Settings.getVolumePage()) {
            if (keyCode == KeyEvent.KEYCODE_VOLUME_DOWN || keyCode == KeyEvent.KEYCODE_VOLUME_UP) {
                return true;
            }
        }

        // Check keyboard and Dpad
        if (keyCode == KeyEvent.KEYCODE_PAGE_UP || keyCode == KeyEvent.KEYCODE_PAGE_DOWN || keyCode == KeyEvent.KEYCODE_DPAD_LEFT || keyCode == KeyEvent.KEYCODE_DPAD_UP || keyCode == KeyEvent.KEYCODE_DPAD_RIGHT || keyCode == KeyEvent.KEYCODE_DPAD_DOWN || keyCode == KeyEvent.KEYCODE_DPAD_CENTER || keyCode == KeyEvent.KEYCODE_SPACE || keyCode == KeyEvent.KEYCODE_MENU) {
            return true;
        }

        return super.onKeyUp(keyCode, event);
    }

//    private GalleryPageView findPageByIndex(int index) {
//        if (mGalleryView != null) {
//            return mGalleryView.findPageByIndex(index);
//        } else {
//            return null;
//        }
//    }

    private void autoRead(View view) {
        // [ENHANCEMENT] Use silky vsync Smooth Auto-Scroll in Vertical/Webtoon Modern Reader
        if (mReaderHost != null && mReaderHost.isModernEngine() && mReaderHost.isVerticalEngine()) {
            boolean active = mReaderHost.toggleSmoothAutoScroll();
            autoTransferring = active;
            if (mAutoTransferPanel != null) {
                mAutoTransferPanel.setImageResource(
                        active ? R.drawable.ic_pause_circle : R.drawable.ic_start_play_24);
            }
            if (active && mSeekBarPanel != null && mSeekBarPanel.getVisibility() == View.VISIBLE) {
                SimpleHandler.getInstance().removeCallbacks(mHideSliderRunnable);
                SimpleHandler.getInstance().postDelayed(mHideSliderRunnable, 600);
            }
            return;
        }

        autoTransferring = !autoTransferring;
        if (mAutoTransferPanel == null) {
            return;
        }

        if (!autoTransferring) {
            mAutoTransferPanel.setImageResource(R.drawable.ic_start_play_24);
            transferService.shutdown();
        } else {
            mAutoTransferPanel.setImageResource(R.drawable.ic_pause_circle);
            if (transferService.isShutdown()) {
                transferService = Executors.newSingleThreadScheduledExecutor();
            }
            long initialDelay = Settings.getStartTransferTime();
            long waitTime = initialDelay * 2L;
            try {
                transferService.scheduleWithFixedDelay(() -> transHandle.post(() -> {
                    if (mReaderHost == null) {
                        return;
                    }
                    if (mLayoutMode == GalleryView.LAYOUT_RIGHT_TO_LEFT) {
                        mReaderHost.pageLeft();
                    } else {
                        mReaderHost.pageRight();
                    }
                }), initialDelay, waitTime, TimeUnit.SECONDS);
            } catch (IllegalArgumentException ignore) {

            }
        }
    }

    public boolean onGenericMotion(View view, MotionEvent motionEvent) {
        if (mGalleryView == null) {
            return false;
        }

        if (motionEvent.isFromSource(InputDevice.SOURCE_CLASS_POINTER)) {
            if (motionEvent.getAction() == MotionEvent.ACTION_SCROLL) {
                float scrollY = motionEvent.getAxisValue(MotionEvent.AXIS_VSCROLL);
                if (scrollY == 0) return false;  // wrong input
                if (mLayoutMode == GalleryView.LAYOUT_RIGHT_TO_LEFT) {
                    if (scrollY > 0) {
                        mGalleryView.pageLeft();
                    } else {
                        mGalleryView.pageRight();
                    }
                } else {
                    if (scrollY < 0) {
                        mGalleryView.pageLeft();
                    } else {
                        mGalleryView.pageRight();
                    }
                }
                return true;
            }
        }
        return false;
    }

    @SuppressLint("SetTextI18n")
    private void updateProgress() {
        if (mProgress == null) {
            return;
        }
        if (mSize <= 0 || mCurrentIndex < 0) {
            mProgress.setText(null);
        } else {
            mProgress.setText((mCurrentIndex + 1) + "/" + mSize);
        }
    }

    @SuppressLint("SetTextI18n")
    private void updateSlider() {
        if (mSeekBar == null || mRightText == null || mLeftText == null || mSize <= 0 || mCurrentIndex < 0) {
            return;
        }

        TextView start;
        TextView end;
        if (mLayoutMode == GalleryView.LAYOUT_RIGHT_TO_LEFT) {
            start = mRightText;
            end = mLeftText;
            mSeekBar.setReverse(true);
        } else {
            start = mLeftText;
            end = mRightText;
            mSeekBar.setReverse(false);
        }
        start.setText(Integer.toString(mCurrentIndex + 1));
        end.setText(Integer.toString(mSize));
        mSeekBar.setMax(mSize - 1);
        mSeekBar.setProgress(mCurrentIndex);
    }

    @Override
    @SuppressLint("SetTextI18n")
    public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
        TextView start;
        if (mLayoutMode == GalleryView.LAYOUT_RIGHT_TO_LEFT) {
            start = mRightText;
        } else {
            start = mLeftText;
        }
        if (fromUser && null != start) {
            start.setText(Integer.toString(progress + 1));
        }
    }

    @Override
    public void onStartTrackingTouch(SeekBar seekBar) {
        SimpleHandler.getInstance().removeCallbacks(mHideSliderRunnable);
    }

    @Override
    public void onStopTrackingTouch(SeekBar seekBar) {
        SimpleHandler.getInstance().postDelayed(mHideSliderRunnable, HIDE_SLIDER_DELAY);
        int progress = seekBar.getProgress();
        if (progress != mCurrentIndex && null != mReaderHost) {
            mReaderHost.setCurrentPage(progress);
        }
    }

    @Override
    public void onUpdateCurrentIndex(int index) {
        if (null != mGalleryProvider) {
            mGalleryProvider.putStartPage(index);
        }
        // [ENHANCEMENT] Keep gallery card read-progress badge cache synced live
        if (null != mGalleryInfo) {
            ReadProgressBadgeCache.update(mGalleryInfo.gid, index);
        }

        NotifyTask task = mNotifyTaskPool.pop();
        if (task == null) {
            task = new NotifyTask();
        }
        task.setData(NotifyTask.KEY_CURRENT_INDEX, index);
        SimpleHandler.getInstance().post(task);
    }

    @Override
    public void onTapSliderArea() {
        NotifyTask task = mNotifyTaskPool.pop();
        if (task == null) {
            task = new NotifyTask();
        }
        task.setData(NotifyTask.KEY_TAP_SLIDER_AREA, 0);
        SimpleHandler.getInstance().post(task);
    }

    @Override
    public void onTapMenuArea() {
        NotifyTask task = mNotifyTaskPool.pop();
        if (task == null) {
            task = new NotifyTask();
        }
        task.setData(NotifyTask.KEY_TAP_MENU_AREA, 0);
        SimpleHandler.getInstance().post(task);
    }

    @Override
    public void onTapErrorText(int index) {
        NotifyTask task = mNotifyTaskPool.pop();
        if (task == null) {
            task = new NotifyTask();
        }
        task.setData(NotifyTask.KEY_TAP_ERROR_TEXT, index);
        SimpleHandler.getInstance().post(task);
    }

    @Override
    public void onLongPressPage(int index) {
        NotifyTask task = mNotifyTaskPool.pop();
        if (task == null) {
            task = new NotifyTask();
        }
        task.setData(NotifyTask.KEY_LONG_PRESS_PAGE, index);
        SimpleHandler.getInstance().post(task);
    }

    @Override
    public void onAutoTransferDone() {
        if (mReaderHost != null && mReaderHost.isSmoothAutoScrollActive()) {
            mReaderHost.stopSmoothAutoScroll();
            autoTransferring = false;
            return;
        }
        if (autoTransferring) {
            autoRead(mAutoTransferPanel);
        }
    }

//    @Override
//    public boolean onGenericMotionEvent(MotionEvent event) {
//        //The input source is a pointing device associated with a display.
//        //输入源为可显示的指针设备，如：mouse pointing device(鼠标指针),stylus pointing device(尖笔设备)
//        if (0 != (event.getSource() & InputDevice.SOURCE_CLASS_POINTER)) {
//            switch (event.getAction()) {
//                // process the scroll wheel movement...处理滚轮事件
//                case MotionEvent.ACTION_SCROLL:
//                    //获得垂直坐标上的滚动方向,也就是滚轮向下滚
//                    if (event.getAxisValue(MotionEvent.AXIS_VSCROLL) < 0.0f) {
//                        Log.i("fortest::onGenericMotionEvent", "down");
//                    }
//                    //获得垂直坐标上的滚动方向,也就是滚轮向上滚
//                    else {
//                        Log.i("fortest::onGenericMotionEvent", "up");
//                    }
//                    return true;
//            }
//        }
//        return super.onGenericMotionEvent(event);
//    }


    private void showSlider(View sliderPanel, ObjectAnimator animator) {
        if (null != animator) {
            animator.cancel();
        }
        if (sliderPanel == mAutoTransferPanel || sliderPanel == mBookmarkButton) {
            sliderPanel.setTranslationX(sliderPanel.getWidth());
            animator = ObjectAnimator.ofFloat(sliderPanel, "translationX", 0.0f);
        } else {
            sliderPanel.setTranslationY(sliderPanel.getHeight());
            animator = ObjectAnimator.ofFloat(sliderPanel, "translationY", 0.0f);
        }

        sliderPanel.setVisibility(View.VISIBLE);


        animator.setDuration(SLIDER_ANIMATION_DURING);
        animator.setInterpolator(AnimationUtils.FAST_SLOW_INTERPOLATOR);
        animator.addUpdateListener(mUpdateSliderListener);
        animator.addListener(mShowSliderListener);
        animator.start();

        if (null != mSystemUiHelper) {
            mSystemUiHelper.show();
            mShowSystemUi = true;
        }
    }


    private void hideSlider(View sliderPanel, ObjectAnimator animator) {
        if (null != animator) {
            animator.cancel();
        }
        if (sliderPanel == mAutoTransferPanel || sliderPanel == mBookmarkButton) {
            animator = ObjectAnimator.ofFloat(sliderPanel, "translationX", sliderPanel.getWidth());
        } else {
            animator = ObjectAnimator.ofFloat(sliderPanel, "translationY", sliderPanel.getHeight());
        }

        animator.setDuration(SLIDER_ANIMATION_DURING);
        animator.setInterpolator(AnimationUtils.SLOW_FAST_INTERPOLATOR);
        animator.addUpdateListener(mUpdateSliderListener);
        animator.addListener(mHideSliderListener);
        animator.start();

        if (null != mSystemUiHelper) {
            mSystemUiHelper.hide();
            mShowSystemUi = false;
        }
    }

    /**
     * @param lightness 0 - 200
     */
    private void setScreenLightness(boolean enable, int lightness) {
        if (null == mMaskView) {
            return;
        }

        Window w = getWindow();
        WindowManager.LayoutParams lp = w.getAttributes();
        if (enable) {
            lightness = MathUtils.clamp(lightness, 0, 200);
            if (lightness > 100) {
                mMaskView.setColor(0);
                // Avoid BRIGHTNESS_OVERRIDE_OFF,
                // screen may be off when lp.screenBrightness is 0.0f
                lp.screenBrightness = Math.max((lightness - 100) / 100.0f, 0.01f);
            } else {
                mMaskView.setColor(MathUtils.lerp(0xde, 0x00, lightness / 100.0f) << 24);
                lp.screenBrightness = 0.01f;
            }
        } else {
            mMaskView.setColor(0);
            lp.screenBrightness = WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE;
        }
        w.setAttributes(lp);
    }

    private void applyReadingRefreshRate() {
        if (!ReadingRefreshRate.isSupported()) {
            return;
        }
        Window window = getWindow();
        WindowManager.LayoutParams lp = window.getAttributes();
        int setting = Settings.getReadingRefreshRateHz();
        if (setting == ReadingRefreshRate.SYSTEM_DEFAULT) {
            lp.preferredRefreshRate = 0f;
            lp.preferredDisplayModeId = 0;
        } else {
            Display.Mode mode = ReadingRefreshRate.findBestMode(getDisplay(), setting);
            if (mode != null) {
                lp.preferredDisplayModeId = mode.getModeId();
                lp.preferredRefreshRate = 0f;
            } else {
                lp.preferredRefreshRate = 0f;
                lp.preferredDisplayModeId = 0;
            }
        }
        window.setAttributes(lp);
    }

    private void shareImage(int page) {
        if (null == mGalleryProvider) {
            return;
        }

        File dir = new File(getCacheDir(), "shared-pages/" + UUID.randomUUID());
        if (!dir.mkdirs()) {
            Toast.makeText(this, R.string.error_cant_create_temp_file, Toast.LENGTH_SHORT).show();
            return;
        }
        UniFile file;
        if (null == (file = mGalleryProvider.save(page, UniFile.fromFile(dir), mGalleryProvider.getImageFilename(page)))) {
            Toast.makeText(this, R.string.error_cant_save_image, Toast.LENGTH_SHORT).show();
            return;
        }
        String filename = file.getName();
        if (filename == null || file.length() <= 0) {
            Toast.makeText(this, R.string.error_cant_save_image, Toast.LENGTH_SHORT).show();
            return;
        }


        String mimeType = MimeTypeMap.getSingleton().getMimeTypeFromExtension(MimeTypeMap.getFileExtensionFromUrl(filename));
        if (TextUtils.isEmpty(mimeType)) {
            mimeType = "image/jpeg";
        }

        Uri uri = FileProvider.getUriForFile(this, getPackageName() + ".fileprovider",
                new File(dir, filename));
        Intent intent = new Intent(Intent.ACTION_SEND);
        intent.putExtra(Intent.EXTRA_STREAM, uri);
        intent.setType(mimeType);
        intent.setClipData(ClipData.newRawUri(filename, uri));
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);

        try {
            startActivity(Intent.createChooser(intent, getString(R.string.share_image)));
        } catch (Throwable e) {
            ExceptionUtils.throwIfFatal(e);
            Toast.makeText(this, R.string.error_cant_find_activity, Toast.LENGTH_SHORT).show();
        }
    }

    /**
     * 把当前页的站点原图保存到相册目录，或先下到缓存再交给用户选路径。
     * 下载在后台进行，全屏显示进度，可能消耗 GP，不会改阅读缓存。页面没有原图链接时改为保存当前阅读图。
     */
    private void saveOriginalImage(int page, boolean pickLocation) {
        if (!(mGalleryProvider instanceof EhGalleryProvider)) {
            return;
        }
        final EhGalleryProvider provider = (EhGalleryProvider) mGalleryProvider;
        showOriginSaveLoading();
        final SpiderQueen.OriginSaveControl control = new SpiderQueen.OriginSaveControl();
        mOriginSaveControl = control;
        final String filename = provider.getImageFilename(page) + "-origin";
        IoThreadPoolExecutor.Companion.getInstance().execute(() -> {
            control.attachWorker(Thread.currentThread());
            try {
                // [ENHANCEMENT] Always stage original image into cacheDir first so public MediaStore publish
                // (Pictures/KomaFlow) works on Android 10-15 without requiring All Files Access.
                File dir = getCacheDir();
                if (dir == null) {
                    SimpleHandler.getInstance().post(() -> {
                        hideOriginSaveLoading();
                        if (!isFinishing()) {
                            Toast.makeText(GalleryActivity.this, R.string.error_cant_save_image, Toast.LENGTH_SHORT).show();
                        }
                    });
                    return;
                }
                SpiderQueen.OriginSaveResult result = provider.saveOrigin(page, UniFile.fromFile(dir), filename,
                        (percent, lengthKnown) -> SimpleHandler.getInstance().post(() ->
                                updateOriginSaveProgress(percent, lengthKnown)),
                        control);
                if (!pickLocation && result.file != null && !result.cancelled && !result.noOrigin) {
                    String savedName = result.file.getName();
                    GalleryMediaSaver.SavedMediaResult saved = GalleryMediaSaver.saveFileToPublicGallery(
                            GalleryActivity.this,
                            result.file,
                            savedName != null ? savedName : (filename + ".jpg")
                    );
                    result.file.delete();
                    SimpleHandler.getInstance().post(() -> {
                        hideOriginSaveLoading();
                        mOriginSaveControl = null;
                        if (isFinishing()) {
                            return;
                        }
                        if (saved.getSuccess() && saved.getDisplayPath() != null) {
                            Toast.makeText(GalleryActivity.this,
                                    getString(R.string.image_saved, saved.getDisplayPath()),
                                    Toast.LENGTH_SHORT).show();
                        } else {
                            Toast.makeText(GalleryActivity.this,
                                    saved.getError() != null ? saved.getError() : getString(R.string.error_cant_save_image),
                                    Toast.LENGTH_LONG).show();
                        }
                    });
                    return;
                }
                SimpleHandler.getInstance().post(() -> deliverOriginSave(page, pickLocation, result));
            } finally {
                Thread.interrupted();
            }
        });
    }

    /**
     * 取消正在进行的原图保存，并立刻收起加载层。
     */
    private void cancelOriginSave() {
        SpiderQueen.OriginSaveControl control = mOriginSaveControl;
        if (control != null) {
            control.cancel();
        }
        hideOriginSaveLoading();
    }

    /**
     * 原图保存进行中时盖住阅读页，先显示不定进度。没有加载层时不做任何事。
     */
    private void showOriginSaveLoading() {
        if (mOriginSaveLoading == null || mOriginSaveProgress == null) {
            return;
        }
        mOriginSaveProgress.setIndeterminate(true);
        mOriginSaveLoading.setVisibility(View.VISIBLE);
    }

    /**
     * 关掉原图保存的全屏加载层。下载结束、失败或改走普通保存之前调用。
     */
    private void hideOriginSaveLoading() {
        if (mOriginSaveLoading != null) {
            mOriginSaveLoading.setVisibility(View.GONE);
        }
    }

    /**
     * 原图全屏加载是否还盖在阅读页上。用来拦住返回和翻页。
     */
    private boolean isOriginSaveLoading() {
        return mOriginSaveLoading != null && mOriginSaveLoading.getVisibility() == View.VISIBLE;
    }

    /**
     * 按已下载比例更新圆形进度。总长度未知时保持不定进度，加载层已关闭则忽略。
     * ProgressView 的进度是 0 到 1。
     */
    private void updateOriginSaveProgress(int percent, boolean lengthKnown) {
        if (!isOriginSaveLoading() || mOriginSaveProgress == null) {
            return;
        }
        if (lengthKnown) {
            mOriginSaveProgress.setIndeterminate(false);
            mOriginSaveProgress.setProgress(percent / 100f);
        } else {
            mOriginSaveProgress.setIndeterminate(true);
        }
    }

    /**
     * 在主线程处理原图保存结果：没有原图链接时退回普通保存，选路径时再打开文档选择器。
     */
    private void deliverOriginSave(int page, boolean pickLocation, SpiderQueen.OriginSaveResult result) {
        hideOriginSaveLoading();
        mOriginSaveControl = null;
        if (isFinishing() || result.cancelled) {
            return;
        }
        if (result.noOrigin) {
            Toast.makeText(this, R.string.page_menu_save_origin_already, Toast.LENGTH_SHORT).show();
            if (pickLocation) {
                saveImageTo(page);
            } else {
                saveImage(page);
            }
            return;
        }
        if (result.file == null) {
            Toast.makeText(this,
                    result.error != null ? result.error : getString(R.string.error_cant_save_image),
                    Toast.LENGTH_SHORT).show();
            return;
        }
        if (pickLocation) {
            String savedName = result.file.getName();
            if (savedName == null) {
                Toast.makeText(this, R.string.error_cant_save_image, Toast.LENGTH_SHORT).show();
                return;
            }
            mCacheFileName = savedName;
            Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT);
            intent.addCategory(Intent.CATEGORY_OPENABLE);
            intent.setType(GalleryMediaSaver.resolveMimeType(savedName));
            intent.putExtra(Intent.EXTRA_TITLE, savedName);
            try {
                startActivityForResult(intent, WRITE_REQUEST_CODE);
            } catch (Throwable e) {
                ExceptionUtils.throwIfFatal(e);
                Toast.makeText(this, R.string.error_cant_find_activity, Toast.LENGTH_SHORT).show();
            }
            return;
        }
        Toast.makeText(this, getString(R.string.image_saved, result.file.getUri()), Toast.LENGTH_SHORT).show();
        sendBroadcast(new Intent(Intent.ACTION_MEDIA_SCANNER_SCAN_FILE, result.file.getUri()));
    }

    private void saveImage(int page) {
        if (null == mGalleryProvider) {
            return;
        }

        // [ENHANCEMENT] Save directly into public Pictures/KomaFlow via MediaStore on Android 10-15
        // so saved images immediately appear in the system Gallery/Photos app with zero permissions.
        final GalleryProvider2 provider = mGalleryProvider;
        final String baseName = provider.getImageFilename(page);
        IoThreadPoolExecutor.Companion.getInstance().execute(() -> {
            File stageDir = getCacheDir();
            if (stageDir == null) {
                SimpleHandler.getInstance().post(() -> {
                    if (!isFinishing()) {
                        Toast.makeText(GalleryActivity.this, R.string.error_cant_save_image, Toast.LENGTH_SHORT).show();
                    }
                });
                return;
            }
            UniFile staged = provider.save(page, UniFile.fromFile(stageDir), baseName + "-save");
            if (staged == null) {
                SimpleHandler.getInstance().post(() -> {
                    if (!isFinishing()) {
                        Toast.makeText(GalleryActivity.this, R.string.error_cant_save_image, Toast.LENGTH_SHORT).show();
                    }
                });
                return;
            }
            String ext = staged.getName() != null && staged.getName().contains(".")
                    ? staged.getName().substring(staged.getName().lastIndexOf('.'))
                    : ".jpg";
            GalleryMediaSaver.SavedMediaResult saved = GalleryMediaSaver.saveFileToPublicGallery(
                    GalleryActivity.this, staged, baseName + ext);
            staged.delete();
            SimpleHandler.getInstance().post(() -> {
                if (isFinishing()) {
                    return;
                }
                if (saved.getSuccess() && saved.getDisplayPath() != null) {
                    Toast.makeText(GalleryActivity.this,
                            getString(R.string.image_saved, saved.getDisplayPath()),
                            Toast.LENGTH_SHORT).show();
                } else {
                    Toast.makeText(GalleryActivity.this,
                            saved.getError() != null ? saved.getError() : getString(R.string.error_cant_save_image),
                            Toast.LENGTH_LONG).show();
                }
            });
        });
    }

    private void saveImageTo(int page) {
        if (null == mGalleryProvider) {
            return;
        }
        File dir = getCacheDir();
        UniFile file;
        if (null == (file = mGalleryProvider.save(page, UniFile.fromFile(dir), mGalleryProvider.getImageFilename(page)))) {
            Toast.makeText(this, R.string.error_cant_save_image, Toast.LENGTH_SHORT).show();
            return;
        }
        String filename = file.getName();
        if (filename == null) {
            Toast.makeText(this, R.string.error_cant_save_image, Toast.LENGTH_SHORT).show();
            return;
        }
        mCacheFileName = filename;
        Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType(GalleryMediaSaver.resolveMimeType(filename));
        intent.putExtra(Intent.EXTRA_TITLE, filename);
        try {
            startActivityForResult(intent, WRITE_REQUEST_CODE);
//            registerForActivityResult(intent, WRITE_REQUEST_CODE);
//            registerForActivityResult(new ActivityResultContracts.StartActivityForResult(), this::saveImageDats)
//                    .launch(intent);
        } catch (Throwable e) {
            ExceptionUtils.throwIfFatal(e);
            Toast.makeText(this, R.string.error_cant_find_activity, Toast.LENGTH_SHORT).show();
        }
    }

    @Override
    public void onActivityResult(int requestCode, int resultCode, Intent resultData) {
        super.onActivityResult(requestCode, resultCode, resultData);
        if (requestCode == WRITE_REQUEST_CODE && resultCode == Activity.RESULT_OK) {
            if (resultData != null) {
                Uri uri = resultData.getData();
                String filepath = getCacheDir() + "/" + mCacheFileName;
                File cacheFile = new File(filepath);

                InputStream is = null;
                OutputStream os = null;
                ContentResolver resolver = getContentResolver();

                boolean copied = false;
                try {
                    is = new FileInputStream(cacheFile);
                    os = resolver.openOutputStream(uri);
                    if (os != null) {
                        IOUtils.copy(is, os);
                        os.flush();
                        copied = true;
                    }
                } catch (IOException e) {
                    e.printStackTrace();
                } finally {
                    IOUtils.closeQuietly(is);
                    IOUtils.closeQuietly(os);
                }

                cacheFile.delete();

                if (copied) {
                    Toast.makeText(this, getString(R.string.image_saved, uri.getPath()), Toast.LENGTH_SHORT).show();
                } else {
                    Toast.makeText(this, R.string.error_cant_save_image, Toast.LENGTH_SHORT).show();
                }
            }
        }
    }

    private void saveImageDats(ActivityResult result) {
        if (result == null) {
            return;
        }
        if (result.getResultCode() != Activity.RESULT_OK) {
            return;
        }
        Intent resultData = result.getData();
        if (resultData != null) {
            Uri uri = resultData.getData();
            String filepath = getCacheDir() + "/" + mCacheFileName;
            File cacheFile = new File(filepath);

            InputStream is = null;
            OutputStream os = null;
            ContentResolver resolver = getContentResolver();

            try {
                is = new FileInputStream(cacheFile);
                os = resolver.openOutputStream(uri);
                IOUtils.copy(is, os);
            } catch (IOException e) {
                e.printStackTrace();
            } finally {
                IOUtils.closeQuietly(is);
                IOUtils.closeQuietly(os);
            }

            boolean deleted = cacheFile.delete();
            if (!deleted) {
                cacheFile.deleteOnExit();
            }

            Toast.makeText(this, getString(R.string.image_saved, uri.getPath()), Toast.LENGTH_SHORT).show();
            // Sync media store
            sendBroadcast(new Intent(Intent.ACTION_MEDIA_SCANNER_SCAN_FILE, uri));
        }
    }


    private void showPageDialog(final int page) {
        Resources resources = GalleryActivity.this.getResources();
        AlertDialog.Builder builder = new AlertDialog.Builder(GalleryActivity.this);
        builder.setTitle(resources.getString(R.string.page_menu_title, page + 1));

        final boolean hasBookmarkOption = getCurrentGid() > 0L;
        final boolean hasReplayGifOption = mReaderHost != null && mReaderHost.isPageAnimated(page);
        final String bookmarkLabel = hasBookmarkOption
                ? getString(GalleryReaderPreferencesStore.isBookmarked(this, getCurrentGid(), page)
                        ? R.string.enh_bookmark_remove : R.string.enh_bookmark_add)
                : null;

        java.util.ArrayList<CharSequence> itemList = new java.util.ArrayList<>();
        itemList.add(getString(R.string.page_menu_refresh));
        itemList.add(getString(R.string.page_menu_share));
        itemList.add(getString(R.string.page_menu_save));
        itemList.add(getString(R.string.page_menu_save_to));
        boolean signedIn = Settings.isLogin() || com.hippo.ehviewer.EhApplication.getEhCookieStore(this).hasSignedIn();
        if (mGalleryProvider instanceof EhGalleryProvider && signedIn) {
            itemList.add(getString(R.string.page_menu_save_origin));
            itemList.add(getString(R.string.page_menu_save_origin_to));
        }
        final int replayGifIndex = hasReplayGifOption ? itemList.size() : -1;
        if (hasReplayGifOption) {
            itemList.add(getString(R.string.enh_reader_replay_gif));
        }
        final int bookmarkIndex = hasBookmarkOption ? itemList.size() : -1;
        if (hasBookmarkOption) {
            itemList.add(bookmarkLabel);
        }
        final CharSequence[] items = itemList.toArray(new CharSequence[0]);
        pageDialogListener(builder, items, page, replayGifIndex, bookmarkIndex);
        builder.show();
    }

    private void pageDialogListener(AlertDialog.Builder builder, CharSequence[] items, int page, int replayGifIndex, int bookmarkIndex) {
        builder.setItems(items, (dialog, which) -> {
            if (mGalleryProvider == null) {
                return;
            }
            if (replayGifIndex >= 0 && which == replayGifIndex) {
                if (mReaderHost != null) {
                    mReaderHost.replayPageAnimation(page);
                }
                return;
            }
            if (bookmarkIndex >= 0 && which == bookmarkIndex) {
                togglePageBookmark(page);
                return;
            }

            switch (which) {
                case 0: // Refresh
                    if (mReaderHost != null && mReaderHost.isModernEngine()) {
                        mReaderHost.refreshPage(page);
                    } else {
                        mGalleryProvider.removeCache(page);
                        mGalleryProvider.forceRequest(page);
                    }
                    break;
                case 1: // Share
                    shareImage(page);
                    break;
                case 2: // Save
                    saveImage(page);
                    break;
                case 3: // Save to
                    saveImageTo(page);
                    break;
                case 4: // Save original
                    saveOriginalImage(page, false);
                    break;
                case 5: // Save original to
                    saveOriginalImage(page, true);
                    break;
            }
        });
    }

    private class GalleryMenuHelper implements DialogInterface.OnClickListener {

        private final View mView;
        private final android.widget.Button mRetryFailedBtn;
        private final Spinner mScreenRotation;
        private final Spinner mReadingDirection;
        private final SwitchCompat mPerGalleryDirection;
        private final Spinner mTapZoneMode;
        private final SwitchCompat mModernWebtoonReader;
        private final Spinner mDualPageMode;
        private final SwitchCompat mDualPageCoverOffset;
        private final TextView mMaxGifsLabel;
        private final SeekBar mMaxGifsSeekBar;
        private final TextView mGifPlaybackCountLabel;
        private final SeekBar mGifPlaybackCountSeekBar;
        private final TextView mPreloadAheadLabel;
        private final SeekBar mPreloadAheadSeekBar;
        private final Spinner mScaleMode;
        private final Spinner mStartPosition;
        private final SeekBar mStartTransferTime;
        private final SwitchCompat mKeepScreenOn;
        private final SwitchCompat mShowClock;
        private final SwitchCompat mShowProgress;
        private final SwitchCompat mShowBattery;
        private final SwitchCompat mShowPageInterval;
        private final SwitchCompat mVolumePage;
        private final SwitchCompat mReverseVolumePage;
        private final SwitchCompat mReadingFullscreen;
        private final SwitchCompat mCustomScreenLightness;
        private final SeekBar mScreenLightness;

        @SuppressLint("InflateParams")
        public GalleryMenuHelper(Context context) {
            mView = LayoutInflater.from(context).inflate(R.layout.dialog_gallery_menu, null);
            mRetryFailedBtn = mView.findViewById(R.id.enh_retry_failed_menu_btn);
            mScreenRotation = mView.findViewById(R.id.screen_rotation);
            mReadingDirection = mView.findViewById(R.id.reading_direction);
            mPerGalleryDirection = mView.findViewById(R.id.enh_per_gallery_direction);
            mTapZoneMode = mView.findViewById(R.id.enh_tap_zone_mode);
            mModernWebtoonReader = mView.findViewById(R.id.enh_modern_webtoon_reader);
            mDualPageMode = mView.findViewById(R.id.enh_dual_page_mode);
            mDualPageCoverOffset = mView.findViewById(R.id.enh_dual_page_cover_offset);
            mMaxGifsLabel = mView.findViewById(R.id.enh_max_gifs_label);
            mMaxGifsSeekBar = mView.findViewById(R.id.enh_max_gifs_seekbar);
            mGifPlaybackCountLabel = mView.findViewById(R.id.enh_gif_playback_count_label);
            mGifPlaybackCountSeekBar = mView.findViewById(R.id.enh_gif_playback_count_seekbar);
            mPreloadAheadLabel = mView.findViewById(R.id.enh_preload_ahead_label);
            mPreloadAheadSeekBar = mView.findViewById(R.id.enh_preload_ahead_seekbar);
            mScaleMode = mView.findViewById(R.id.page_scaling);
            mStartPosition = mView.findViewById(R.id.start_position);
            mStartTransferTime = mView.findViewById(R.id.start_transfer_time);
            mKeepScreenOn = mView.findViewById(R.id.keep_screen_on);
            mShowClock = mView.findViewById(R.id.show_clock);
            mShowProgress = mView.findViewById(R.id.show_progress);
            mShowBattery = mView.findViewById(R.id.show_battery);
            mShowPageInterval = mView.findViewById(R.id.show_page_interval);
            mVolumePage = mView.findViewById(R.id.volume_page);
            mReverseVolumePage = mView.findViewById(R.id.reverse_volume_page);
            mReadingFullscreen = mView.findViewById(R.id.reading_fullscreen);
            mCustomScreenLightness = mView.findViewById(R.id.custom_screen_lightness);
            mScreenLightness = mView.findViewById(R.id.screen_lightness);

            int failedCount = mReaderHost != null ? mReaderHost.getFailedPageCount() : 0;
            if (mRetryFailedBtn != null) {
                if (failedCount > 0) {
                    mRetryFailedBtn.setVisibility(View.VISIBLE);
                    mRetryFailedBtn.setText(context.getString(R.string.enh_reader_retry_failed_button, failedCount));
                    mRetryFailedBtn.setOnClickListener(v -> {
                        retryAllFailedPagesWithFeedback();
                        mRetryFailedBtn.setVisibility(View.GONE);
                    });
                } else {
                    mRetryFailedBtn.setVisibility(View.GONE);
                }
            }

            long gid = getCurrentGid();
            mScreenRotation.setSelection(Settings.getScreenRotation());
            mReadingDirection.setSelection(
                    GalleryReaderPreferencesStore.getEffectiveReadingDirection(
                            context, gid, Settings.getReadingDirection()));
            if (mPerGalleryDirection != null) {
                if (gid > 0L) {
                    mPerGalleryDirection.setVisibility(View.VISIBLE);
                    mPerGalleryDirection.setChecked(
                            GalleryReaderPreferencesStore.hasGalleryReadingDirectionOverride(context, gid));
                } else {
                    mPerGalleryDirection.setVisibility(View.GONE);
                }
            }
            if (mTapZoneMode != null) {
                mTapZoneMode.setSelection(EnhancementSettings.getTapZoneMode(context));
            }
            if (mModernWebtoonReader != null) {
                mModernWebtoonReader.setChecked(EnhancementSettings.isModernReaderEnabled(context));
            }
            if (mDualPageMode != null) {
                mDualPageMode.setSelection(EnhancementSettings.getDualPageMode(context));
            }
            if (mDualPageCoverOffset != null) {
                mDualPageCoverOffset.setChecked(EnhancementSettings.isDualPageCoverOffset(context));
            }
            if (mMaxGifsSeekBar != null && mMaxGifsLabel != null) {
                int currentMaxGifs = EnhancementSettings.getMaxConcurrentGifAnimations(context);
                mMaxGifsSeekBar.setProgress(currentMaxGifs - 1);
                mMaxGifsLabel.setText(context.getString(R.string.enh_reader_max_concurrent_gifs, currentMaxGifs));
                mMaxGifsSeekBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
                    @Override
                    public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                        mMaxGifsLabel.setText(context.getString(R.string.enh_reader_max_concurrent_gifs, progress + 1));
                    }
                    @Override
                    public void onStartTrackingTouch(SeekBar seekBar) {}
                    @Override
                    public void onStopTrackingTouch(SeekBar seekBar) {}
                });
            }
            if (mGifPlaybackCountSeekBar != null && mGifPlaybackCountLabel != null) {
                int currentGifPlays = EnhancementSettings.getGifPlaybackCount(context);
                mGifPlaybackCountSeekBar.setProgress(currentGifPlays);
                mGifPlaybackCountLabel.setText(formatGifPlaybackCountLabel(context, currentGifPlays));
                mGifPlaybackCountSeekBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
                    @Override
                    public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                        mGifPlaybackCountLabel.setText(formatGifPlaybackCountLabel(context, progress));
                    }
                    @Override
                    public void onStartTrackingTouch(SeekBar seekBar) {}
                    @Override
                    public void onStopTrackingTouch(SeekBar seekBar) {}
                });
            }
            if (mPreloadAheadSeekBar != null && mPreloadAheadLabel != null) {
                int currentPreload = EnhancementSettings.getReaderPreloadAhead(context);
                mPreloadAheadSeekBar.setProgress(currentPreload - 1);
                mPreloadAheadLabel.setText(context.getString(R.string.enh_reader_preload_ahead_label, currentPreload));
                mPreloadAheadSeekBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
                    @Override
                    public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                        mPreloadAheadLabel.setText(context.getString(R.string.enh_reader_preload_ahead_label, progress + 1));
                    }
                    @Override
                    public void onStartTrackingTouch(SeekBar seekBar) {}
                    @Override
                    public void onStopTrackingTouch(SeekBar seekBar) {}
                });
            }
            mScaleMode.setSelection(Settings.getPageScaling());
            mStartPosition.setSelection(Settings.getStartPosition());
            mStartTransferTime.setProgress(Settings.getStartTransferTime());
            mKeepScreenOn.setChecked(Settings.getKeepScreenOn());
            mShowClock.setChecked(Settings.getShowClock());
            mShowProgress.setChecked(Settings.getShowProgress());
            mShowBattery.setChecked(Settings.getShowBattery());
            mShowPageInterval.setChecked(Settings.getShowPageInterval());
            mVolumePage.setChecked(Settings.getVolumePage());
            mReverseVolumePage.setChecked(Settings.getReverseVolumePage());
            mReadingFullscreen.setChecked(Settings.getReadingFullscreen());
            mCustomScreenLightness.setChecked(Settings.getCustomScreenLightness());
            mScreenLightness.setProgress(Settings.getScreenLightness());
            mScreenLightness.setEnabled(Settings.getCustomScreenLightness());

            mVolumePage.setOnCheckedChangeListener(this::onVolumePageChange);

            if (Settings.getVolumePage()) {
                mReverseVolumePage.setVisibility(View.VISIBLE);

            } else {
                mReverseVolumePage.setVisibility(View.GONE);
            }

            mCustomScreenLightness.setOnCheckedChangeListener((buttonView, isChecked) -> mScreenLightness.setEnabled(isChecked));
        }

        private String formatGifPlaybackCountLabel(Context context, int playCount) {
            if (playCount <= 0) {
                return context.getString(R.string.enh_reader_gif_playback_count_infinite);
            }
            return context.getString(R.string.enh_reader_gif_playback_count_finite, playCount);
        }

        private void onVolumePageChange(CompoundButton compoundButton, boolean b) {
            if (compoundButton.isChecked()) {
                mReverseVolumePage.setVisibility(View.VISIBLE);
            } else {
                mReverseVolumePage.setVisibility(View.GONE);
            }
        }

        public View getView() {
            return mView;
        }

        @Override
        public void onClick(DialogInterface dialog, int which) {
            if (mReaderHost == null) {
                return;
            }

            int screenRotation = mScreenRotation.getSelectedItemPosition();
            int layoutMode = GalleryView.sanitizeLayoutMode(mReadingDirection.getSelectedItemPosition());
            boolean perGalleryOnly = mPerGalleryDirection != null
                    && mPerGalleryDirection.getVisibility() == View.VISIBLE
                    && mPerGalleryDirection.isChecked();
            int tapZoneMode = mTapZoneMode != null
                    ? mTapZoneMode.getSelectedItemPosition()
                    : EnhancementSettings.getTapZoneMode(GalleryActivity.this);
            boolean modernEngine = mModernWebtoonReader != null
                    ? mModernWebtoonReader.isChecked()
                    : EnhancementSettings.isModernReaderEnabled(GalleryActivity.this);
            int dualPageMode = mDualPageMode != null
                    ? mDualPageMode.getSelectedItemPosition()
                    : EnhancementSettings.getDualPageMode(GalleryActivity.this);
            boolean dualCoverOffset = mDualPageCoverOffset != null
                    ? mDualPageCoverOffset.isChecked()
                    : EnhancementSettings.isDualPageCoverOffset(GalleryActivity.this);
            int maxConcurrentGifs = mMaxGifsSeekBar != null
                    ? (mMaxGifsSeekBar.getProgress() + 1)
                    : EnhancementSettings.getMaxConcurrentGifAnimations(GalleryActivity.this);
            int gifPlaybackCount = mGifPlaybackCountSeekBar != null
                    ? mGifPlaybackCountSeekBar.getProgress()
                    : EnhancementSettings.getGifPlaybackCount(GalleryActivity.this);
            int preloadAhead = mPreloadAheadSeekBar != null
                    ? (mPreloadAheadSeekBar.getProgress() + 1)
                    : EnhancementSettings.getReaderPreloadAhead(GalleryActivity.this);
            int scaleMode = GalleryView.sanitizeScaleMode(mScaleMode.getSelectedItemPosition());
            int startPosition = GalleryView.sanitizeStartPosition(mStartPosition.getSelectedItemPosition());
            boolean keepScreenOn = mKeepScreenOn.isChecked();
            boolean showClock = mShowClock.isChecked();
            boolean showProgress = mShowProgress.isChecked();
            boolean showBattery = mShowBattery.isChecked();
            boolean showPageInterval = mShowPageInterval.isChecked();
            boolean volumePage = mVolumePage.isChecked();
            boolean reverseVolumePage = mReverseVolumePage.isChecked();
            boolean readingFullscreen = mReadingFullscreen.isChecked();
            boolean customScreenLightness = mCustomScreenLightness.isChecked();

            int screenLightness = mScreenLightness.getProgress();
            int transferTime = mStartTransferTime.getProgress();

            boolean oldReadingFullscreen = Settings.getReadingFullscreen();

            Settings.putScreenRotation(screenRotation);
            long gid = getCurrentGid();
            if (gid > 0L && perGalleryOnly) {
                GalleryReaderPreferencesStore.setGalleryReadingDirectionOverride(GalleryActivity.this, gid, layoutMode);
            } else {
                if (gid > 0L) {
                    GalleryReaderPreferencesStore.clearGalleryReadingDirectionOverride(GalleryActivity.this, gid);
                }
                Settings.putReadingDirection(layoutMode);
            }
            EnhancementSettings.setTapZoneMode(GalleryActivity.this, tapZoneMode);
            EnhancementSettings.setModernReaderEnabled(GalleryActivity.this, modernEngine);
            EnhancementSettings.setDualPageMode(GalleryActivity.this, dualPageMode);
            EnhancementSettings.setDualPageCoverOffset(GalleryActivity.this, dualCoverOffset);
            EnhancementSettings.setMaxConcurrentGifAnimations(GalleryActivity.this, maxConcurrentGifs);
            EnhancementSettings.setGifPlaybackCount(GalleryActivity.this, gifPlaybackCount);
            EnhancementSettings.setReaderPreloadAhead(GalleryActivity.this, preloadAhead);
            Settings.putPageScaling(scaleMode);
            Settings.putStartPosition(startPosition);
            Settings.putStartTransferTime(transferTime);
            Settings.putKeepScreenOn(keepScreenOn);
            Settings.putShowClock(showClock);
            Settings.putShowProgress(showProgress);
            Settings.putShowBattery(showBattery);
            Settings.putShowPageInterval(showPageInterval);
            Settings.putVolumePage(volumePage);
            Settings.putReadingFullscreen(readingFullscreen);
            Settings.putCustomScreenLightness(customScreenLightness);
            Settings.putScreenLightness(screenLightness);
            Settings.putReverseVolumePage(reverseVolumePage);
            if (!volumePage) {
                mReverseVolumePage.setVisibility(View.GONE);
            } else {
                mReverseVolumePage.setVisibility(View.VISIBLE);
            }

            int orientation;
            switch (screenRotation) {
                default:
                case 0:
                    orientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED;
                    break;
                case 1:
                    orientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT;
                    break;
                case 2:
                    orientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE;
                    break;
                case 3:
                    orientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR;
                    break;
            }
            setRequestedOrientation(orientation);
            boolean wantsVertical = layoutMode == GalleryView.LAYOUT_TOP_TO_BOTTOM;
            boolean engineChanged = modernEngine != mReaderHost.isModernEngine()
                    || (modernEngine && wantsVertical != mReaderHost.isVerticalEngine());
            if (!engineChanged) {
                mReaderHost.setLayoutMode(layoutMode);
                mReaderHost.setScaleMode(scaleMode);
                mReaderHost.setStartPosition(startPosition);
                mReaderHost.setMaxConcurrentGifAnimations(maxConcurrentGifs);
                mReaderHost.setGifPlaybackCount(gifPlaybackCount);
                mReaderHost.setPreloadAhead(preloadAhead);
                mReaderHost.setDualPageConfig(
                        EnhancementSettings.isDualPageActiveForOrientation(GalleryActivity.this),
                        dualCoverOffset
                );
            }
            if (keepScreenOn) {
                getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
            } else {
                getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
            }
            if (mClock != null) {
                mClock.setVisibility(showClock ? View.VISIBLE : View.GONE);
            }
            if (mProgress != null) {
                mProgress.setVisibility(showProgress ? View.VISIBLE : View.GONE);
            }
            if (mBattery != null) {
                mBattery.setVisibility(showBattery ? View.VISIBLE : View.GONE);
            }
            if (!engineChanged) {
                mReaderHost.setPageInterval(
                        showPageInterval ? getResources().getDimensionPixelOffset(R.dimen.gallery_pager_interval) : 0,
                        showPageInterval ? getResources().getDimensionPixelOffset(R.dimen.gallery_scroll_interval) : 0
                );
            }
            setScreenLightness(customScreenLightness, screenLightness);

            // Update slider
            mLayoutMode = layoutMode;
            updateSlider();

            if (oldReadingFullscreen != readingFullscreen || engineChanged) {
                recreate();
            }
        }
    }

    private class NotifyTask implements Runnable {

        public static final int KEY_LAYOUT_MODE = 0;
        public static final int KEY_SIZE = 1;
        public static final int KEY_CURRENT_INDEX = 2;
        public static final int KEY_TAP_SLIDER_AREA = 3;
        public static final int KEY_TAP_MENU_AREA = 4;
        public static final int KEY_TAP_ERROR_TEXT = 5;
        public static final int KEY_LONG_PRESS_PAGE = 6;

        private int mKey;
        private int mValue;

        public void setData(int key, int value) {
            mKey = key;
            mValue = value;
        }

        private void onTapMenuArea() {
            AlertDialog.Builder builder = new AlertDialog.Builder(GalleryActivity.this);
            GalleryMenuHelper helper = new GalleryMenuHelper(builder.getContext());
            builder.setTitle(R.string.gallery_menu_title).setView(helper.getView()).setPositiveButton(android.R.string.ok, helper).show();
        }

        private void onTapSliderArea() {
            if (mSeekBarPanel == null || mSize <= 0 || mCurrentIndex < 0 || mAutoTransferPanel == null) {
                return;
            }

            SimpleHandler.getInstance().removeCallbacks(mHideSliderRunnable);

            if (mSeekBarPanel.getVisibility() == View.VISIBLE) {
                hideSlider(mSeekBarPanel, mSeekBarPanelAnimator);
                hideSlider(mAutoTransferPanel, mAutoTransferAnimator);
                if (mBookmarkButton != null && getCurrentGid() > 0L) {
                    hideSlider(mBookmarkButton, mBookmarkAnimator);
                }
            } else {
                showSlider(mSeekBarPanel, mSeekBarPanelAnimator);
                showSlider(mAutoTransferPanel, mAutoTransferAnimator);
                if (mBookmarkButton != null && getCurrentGid() > 0L) {
                    updateBookmarkIcon();
                    showSlider(mBookmarkButton, mBookmarkAnimator);
                }
                SimpleHandler.getInstance().postDelayed(mHideSliderRunnable, HIDE_SLIDER_DELAY);
            }
        }

        private void onTapErrorText(int index) {
            if (mGalleryProvider != null) {
                mGalleryProvider.forceRequest(index);
            }
        }

        private void onLongPressPage(final int index) {
            showPageDialog(index);
        }

        @Override
        public void run() {
            // [ENHANCEMENT] Avoid BadTokenException if activity is finishing when queued UI task runs
            if (isFinishing() || isDestroyed()) {
                mNotifyTaskPool.push(this);
                return;
            }
            switch (mKey) {
                case KEY_LAYOUT_MODE:
                    GalleryActivity.this.mLayoutMode = mValue;
                    updateSlider();
                    break;
                case KEY_SIZE:
                    GalleryActivity.this.mSize = mValue;
                    updateSlider();
                    updateProgress();
                    break;
                case KEY_CURRENT_INDEX:
                    GalleryActivity.this.mCurrentIndex = mValue;
                    updateSlider();
                    updateProgress();
                    updateBookmarkIcon();
                    break;
                case KEY_TAP_MENU_AREA:
                    onTapMenuArea();
                    break;
                case KEY_TAP_SLIDER_AREA:
                    onTapSliderArea();
                    break;
                case KEY_TAP_ERROR_TEXT:
                    onTapErrorText(mValue);
                    break;
                case KEY_LONG_PRESS_PAGE:
                    onLongPressPage(mValue);
                    break;
            }
            mNotifyTaskPool.push(this);
        }
    }

    private class GalleryAdapter extends SimpleAdapter {

        public GalleryAdapter(@NonNull GLRootView glRootView, @NonNull GalleryProvider provider) {
            super(glRootView, provider);
        }

        @Override
        public void onDataChanged() {
            super.onDataChanged();

            if (mGalleryProvider != null) {
                int size = mGalleryProvider.size();
                NotifyTask task = mNotifyTaskPool.pop();
                if (task == null) {
                    task = new NotifyTask();
                }
                task.setData(NotifyTask.KEY_SIZE, size);
                SimpleHandler.getInstance().post(task);
            }
        }
    }

}
