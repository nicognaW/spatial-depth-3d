import "./global.css";
import React, { useCallback, useEffect, useRef, useState } from "react";
import {
  ActivityIndicator,
  Alert,
  AppState,
  Image,
  Linking,
  PanResponder,
  Pressable,
  ScrollView,
  Text,
  useWindowDimensions,
  View,
} from "react-native";
import { StatusBar } from "expo-status-bar";
import * as ImagePicker from "expo-image-picker";
import {
  SafeAreaProvider,
  useSafeAreaInsets,
} from "react-native-safe-area-context";
import {
  Check,
  Download,
  ExternalLink,
  ImagePlus,
  Layers,
  Plus,
  SlidersHorizontal,
  Sparkles,
  Wallpaper,
  X,
} from "lucide-react-native";

import {
  Badge,
  Button,
  Card,
  CardContent,
  CardDescription,
  CardHeader,
  CardTitle,
  SegmentedTabs,
  Separator,
  Slider,
  Switch,
} from "./src/components/ui/primitives";
import {
  SpatialConfigState,
  SpatialEngine,
  spatialEvents,
  SpatialPhoto,
  SpatialPreviewView,
} from "./src/native/SpatialEngine";
import { jadeHorse } from "./src/theme/jadeHorse";

const DEFAULT_CFG: SpatialConfigState = {
  activePhotoId: "",
  depthStrength: 1.45,
  focusPlane: 0.5,
  twoLayerFill: true,
  depthLight: false,
  motionMode: "tilt",
};

type FormFactor = "cover" | "bar" | "foldWide" | "landscapeBar";

function useFormFactor(): {
  formFactor: FormFactor;
  width: number;
  height: number;
} {
  const { width, height } = useWindowDimensions();
  const longest = Math.max(width, height);
  const shortest = Math.min(width, height);

  // Clamshell cover screen (Z Flip5 native 352x339dp or MultiStar 499x480dp, Razr ~410x400dp):
  // longest side is always < 560dp, unlike any bar phone or book foldable.
  if (longest < 560) {
    return { formFactor: "cover", width, height };
  }
  // Book-style unfolded foldable (Z Fold / Pixel Fold / Mate X) & tablets: both sides spacious
  if (width >= 600 && shortest >= 540) {
    return { formFactor: "foldWide", width, height };
  }
  // Bar phone or Z Flip unfolded rotated into landscape (wide width, compact height)
  if (width >= 600 && width > height) {
    return { formFactor: "landscapeBar", width, height };
  }
  // Standard bar phone portrait & Z Flip unfolded tall inner screen
  return { formFactor: "bar", width, height };
}

function SpatialStudioScreen() {
  const { formFactor, width, height } = useFormFactor();
  const insets = useSafeAreaInsets();

  const isCover = formFactor === "cover";
  const isFoldWide = formFactor === "foldWide";
  const isLandscapeBar = formFactor === "landscapeBar";
  const isSideDock = isFoldWide || isLandscapeBar;

  const [photos, setPhotos] = useState<SpatialPhoto[]>([]);
  const [cfg, setCfg] = useState<SpatialConfigState>(DEFAULT_CFG);
  const [wpActive, setWpActive] = useState(false);
  const [modelReady, setModelReady] = useState(true);
  const [chromeVisible, setChromeVisible] = useState(true);
  const [tuneOpen, setTuneOpen] = useState(false);
  const [busyMsg, setBusyMsg] = useState<string | null>(null);

  const busyRef = useRef(false);
  const tuneRef = useRef(false);
  const photosRef = useRef<SpatialPhoto[]>([]);
  tuneRef.current = tuneOpen;
  photosRef.current = photos;

  const refreshState = useCallback(async () => {
    if (!SpatialEngine) return;
    try {
      const [ready, list, c, active] = await Promise.all([
        SpatialEngine.isModelReady(),
        SpatialEngine.listPhotos(),
        SpatialEngine.getConfig(),
        SpatialEngine.isWallpaperActive(),
      ]);
      setModelReady(ready);
      setPhotos(list);
      setCfg(c);
      setWpActive(active);
    } catch (e) {
      console.warn("refreshState error", e);
    }
  }, []);

  const importModel = useCallback(async () => {
    if (busyRef.current || !SpatialEngine) return;
    busyRef.current = true;
    setBusyMsg("等待选择模型文件...");
    try {
      const ok = await SpatialEngine.pickAndImportModel();
      if (ok) {
        await refreshState();
      }
    } catch (e: unknown) {
      const detail = e instanceof Error ? e.message : "请确认使用有效的 pico_770x434_fp16.onnx 文件。";
      Alert.alert("模型导入失败", detail);
    } finally {
      busyRef.current = false;
      setBusyMsg(null);
    }
  }, [refreshState]);

  const runImport = useCallback(
    async (uriOrPath: string) => {
      if (busyRef.current || !SpatialEngine) return;
      busyRef.current = true;
      setBusyMsg("正在读取照片...");
      try {
        const saved = await SpatialEngine.importPhotoFromUri(uriOrPath);
        await SpatialEngine.selectPhoto(saved.id);
        await refreshState();
      } catch (e) {
        Alert.alert("生成失败", "无法处理这张照片，请换一张重试。");
      } finally {
        busyRef.current = false;
        setBusyMsg(null);
      }
    },
    [refreshState]
  );

  useEffect(() => {
    refreshState();
    const subProgress = spatialEvents?.addListener(
      "SpatialProgress",
      (msg: unknown) => {
        if (busyRef.current && typeof msg === "string") setBusyMsg(msg);
      }
    );
    const subApp = AppState.addEventListener("change", (s) => {
      if (s === "active") {
        refreshState();
      }
    });
    return () => {
      subProgress?.remove();
      subApp.remove();
    };
  }, [refreshState]);

  const pickPhoto = useCallback(async () => {
    if (busyRef.current) return;
    const res = await ImagePicker.launchImageLibraryAsync({
      mediaTypes: ["images"],
      allowsEditing: false,
      quality: 1,
    });
    if (!res.canceled && res.assets?.[0]?.uri) {
      await runImport(res.assets[0].uri);
    }
  }, [runImport]);

  const patchConfig = useCallback(
    async (patch: Partial<SpatialConfigState>, persist = true) => {
      setCfg((prev) => ({ ...prev, ...patch }));
      if (persist && SpatialEngine) {
        try {
          await SpatialEngine.updateConfig(patch);
        } catch (e) {
          console.warn(e);
        }
      }
    },
    []
  );

  const onSelectPhoto = useCallback(async (id: string) => {
    setCfg((prev) => ({ ...prev, activePhotoId: id }));
    await SpatialEngine?.selectPhoto(id);
    const active = await SpatialEngine?.isWallpaperActive();
    setWpActive(!!active);
  }, []);

  const onDeletePhoto = useCallback(
    (item: SpatialPhoto) => {
      Alert.alert("删除这张 3D 照片？", "不会影响手机相册中的原图。", [
        { text: "取消", style: "cancel" },
        {
          text: "删除",
          style: "destructive",
          onPress: async () => {
            await SpatialEngine?.deletePhoto(item.id);
            await refreshState();
          },
        },
      ]);
    },
    [refreshState]
  );

  const draggingRef = useRef(false);
  const canvasPan = useRef(
    PanResponder.create({
      onStartShouldSetPanResponder: () =>
        photosRef.current.length > 0 && !busyRef.current,
      onMoveShouldSetPanResponder: (_, gs) =>
        photosRef.current.length > 0 &&
        !busyRef.current &&
        Math.hypot(gs.dx, gs.dy) > 6,
      onPanResponderGrant: () => {
        draggingRef.current = false;
      },
      onPanResponderMove: (_, gs) => {
        if (!draggingRef.current && Math.hypot(gs.dx, gs.dy) > 8) {
          draggingRef.current = true;
          if (tuneRef.current) setTuneOpen(false);
        }
        if (draggingRef.current) {
          const span = Math.max(140, Math.min(width, height) * 0.42);
          SpatialEngine?.setTouchPeek(true, gs.dx / span, -gs.dy / span);
        }
      },
      onPanResponderRelease: () => {
        if (draggingRef.current) {
          draggingRef.current = false;
          SpatialEngine?.setTouchPeek(false, 0, 0);
        } else if (tuneRef.current) {
          setTuneOpen(false);
        } else {
          setChromeVisible((v) => !v);
        }
      },
      onPanResponderTerminate: () => {
        draggingRef.current = false;
        SpatialEngine?.setTouchPeek(false, 0, 0);
      },
    })
  ).current;

  const isEmpty = photos.length === 0;
  const topPad = isCover
    ? Math.max(12, insets.top)
    : isLandscapeBar
      ? Math.max(10, insets.top)
      : Math.max(16, insets.top + 8);
  const botPad = isCover
    ? Math.max(12, insets.bottom)
    : isLandscapeBar
      ? Math.max(10, insets.bottom)
      : Math.max(18, insets.bottom + 10);
  const sidePad = Math.max(14, insets.left, insets.right);
  const thumbDim = isCover || isLandscapeBar ? 48 : 58;

  const renderTuneControls = (showHeaderClose: boolean) => (
    <Card className={`border-border bg-card/95 ${isCover || isLandscapeBar ? "p-3.5" : "p-4"}`}>
      <View className={`${isCover || isLandscapeBar ? "mb-2" : "mb-3"} flex-row items-center justify-between`}>
        <View className="flex-row items-center gap-2">
          <Sparkles size={15} color={jadeHorse.accent} />
          <Text className="text-sm font-semibold text-jade-50">
            3D 效果调节
          </Text>
        </View>
        {showHeaderClose ? (
          <Button
            variant="ghost"
            size="icon"
            onPress={() => setTuneOpen(false)}
          >
            <X size={16} color={jadeHorse.mutedForeground} />
          </Button>
        ) : null}
      </View>

      <Separator className={isCover || isLandscapeBar ? "mb-2.5" : "mb-3"} />

      <View className={isCover || isLandscapeBar ? "mb-2.5" : "mb-3"}>
        <View className="mb-1 flex-row items-center justify-between">
          <Text className="text-xs font-medium text-foreground">立体强度</Text>
          <Text className="text-xs font-semibold text-primary">
            {Math.round(cfg.depthStrength * 100)}%
          </Text>
        </View>
        <Slider
          value={cfg.depthStrength}
          min={0.4}
          max={1.85}
          onValueChange={(v) => patchConfig({ depthStrength: v }, false)}
          onSlidingComplete={(v) => patchConfig({ depthStrength: v }, true)}
        />
      </View>

      <View className={isCover || isLandscapeBar ? "mb-2.5" : "mb-3.5"}>
        <SegmentedTabs
          value={cfg.motionMode}
          options={[
            { value: "tilt", label: "随手倾转" },
            { value: "breathe", label: "轻柔呼吸" },
          ]}
          onValueChange={(m) => patchConfig({ motionMode: m }, true)}
        />
      </View>

      <View className={isCover || isLandscapeBar ? "gap-2.5" : "gap-3"}>
        {(() => {
          const isThreeLayer = Boolean(
            photos.find((p) => p.id === cfg.activePhotoId)?.hasThreeLayer
          );
          return (
            <View className="flex-row items-center justify-between">
              <View className="pr-3 flex-1">
                <Text className="text-xs font-medium text-foreground">
                  智能防撕裂背景补全
                </Text>
                {!isCover && !isLandscapeBar ? (
                  <Text className="text-[11px] text-muted-foreground">
                    {isThreeLayer
                      ? "当前为三层独立抠图，已原生开启防撕裂"
                      : "大角度倾斜时自动填补前景边缘"}
                  </Text>
                ) : null}
              </View>
              {isThreeLayer ? (
                <Badge variant="secondary" label="三层已启用" />
              ) : (
                <Switch
                  checked={cfg.twoLayerFill}
                  onCheckedChange={(v) => patchConfig({ twoLayerFill: v }, true)}
                />
              )}
            </View>
          );
        })()}

        <View className="flex-row items-center justify-between">
          <View className="pr-3 flex-1">
            <Text className="text-xs font-medium text-foreground">
              倾角立体微光质感
            </Text>
            {!isCover && !isLandscapeBar ? (
              <Text className="text-[11px] text-muted-foreground">
                随握持角度产生细腻表面光泽
              </Text>
            ) : null}
          </View>
          <Switch
            checked={cfg.depthLight}
            onCheckedChange={(v) => patchConfig({ depthLight: v }, true)}
          />
        </View>
      </View>
    </Card>
  );

  const renderGalleryDock = () => (
    <Card className={`border-border bg-card/90 ${isCover ? "p-3" : "p-3.5"}`}>
      <View className="mb-2 flex-row items-center justify-between px-0.5">
        <Text className="text-[11px] text-muted-foreground">
          {isCover ? "拖动预览 3D · 长按删除" : "拖动画面预览 3D 视差 · 长按缩略图删除"}
        </Text>
        <Badge
          variant="secondary"
          label={`${Math.round(cfg.depthStrength * 100)}%`}
        />
      </View>

      <ScrollView
        horizontal
        showsHorizontalScrollIndicator={false}
        className={isCover ? "mb-2.5" : "mb-3"}
        contentContainerStyle={{ gap: 10, alignItems: "center" }}
      >
        <Pressable
          onPress={pickPhoto}
          style={{ width: thumbDim, height: thumbDim }}
          className="items-center justify-center rounded-md border border-dashed border-primary/60 bg-secondary/70 active:opacity-75"
        >
          <Plus size={20} color={jadeHorse.accent} strokeWidth={2.2} />
        </Pressable>

        {photos.map((item) => {
          const selected = item.id === cfg.activePhotoId;
          return (
            <Pressable
              key={item.id}
              onPress={() => onSelectPhoto(item.id)}
              onLongPress={() => onDeletePhoto(item)}
              style={{ width: thumbDim, height: thumbDim }}
              className={`overflow-hidden rounded-md border-2 ${
                selected ? "border-primary" : "border-border"
              }`}
            >
              <Image
                source={{ uri: item.thumbUri }}
                className="h-full w-full"
                resizeMode="cover"
              />
            </Pressable>
          );
        })}
      </ScrollView>

      <Button
        size={isCover ? "default" : "lg"}
        onPress={() => SpatialEngine?.applyLiveWallpaper()}
        label={wpActive ? "已设为动态壁纸 · 重新设置" : "设为动态壁纸"}
        className="gap-2"
      >
        {wpActive ? (
          <Check size={17} color={jadeHorse.darkerBackground} strokeWidth={2.4} />
        ) : (
          <Wallpaper size={17} color={jadeHorse.darkerBackground} strokeWidth={2.2} />
        )}
      </Button>
    </Card>
  );

  return (
    <View className="flex-1 bg-background">
      <StatusBar style="light" />

      {/* 1. Fullscreen Native OpenGL ES 3.0 3D Depth Surface */}
      <View className="absolute inset-0" {...canvasPan.panHandlers}>
        <SpatialPreviewView
          style={{ flex: 1 }}
          photoId={cfg.activePhotoId}
          depthStrength={cfg.depthStrength}
          twoLayerFill={cfg.twoLayerFill}
          depthLight={cfg.depthLight}
          motionMode={cfg.motionMode}
        />
      </View>

      {/* 2. Empty Onboarding State (Model Setup Fallback or Photo Picker) */}
      {isEmpty && !busyMsg ? (
        <View
          className="flex-1 items-center justify-center"
          style={{
            paddingTop: topPad,
            paddingBottom: botPad,
            paddingHorizontal: sidePad + 6,
          }}
        >
          {!modelReady ? (
            <Card className="w-full max-w-[390px] border-border bg-card/95">
              <CardHeader className={`items-center ${isCover ? "p-4 pb-2" : "p-6 pb-3"}`}>
                <View
                  className={`${
                    isCover ? "mb-2.5 h-11 w-11" : "mb-3.5 h-14 w-14"
                  } items-center justify-center rounded-lg border border-primary/40 bg-secondary`}
                >
                  <Download
                    size={isCover ? 21 : 25}
                    color={jadeHorse.accent}
                    strokeWidth={1.8}
                  />
                </View>
                <Badge
                  variant="default"
                  label="ON-DEVICE ONNX DEPTH ENGINE"
                  className="mb-2 self-center"
                />
                <CardTitle
                  className={`text-center text-jade-50 ${
                    isCover ? "text-lg" : "text-xl"
                  }`}
                >
                  导入深度模型权重
                </CardTitle>
                <CardDescription className="mt-1.5 text-center text-muted-foreground">
                  源码构建版未预置模型权重。请先在 xkeyc/ImmersiveVR 获取{" "}
                  pico_770x434_fp16.onnx 后在下方导入（仅需一次）。
                </CardDescription>
              </CardHeader>
              <Separator className="my-1.5 opacity-60" />
              <CardContent
                className={`gap-2.5 ${isCover ? "px-4 pb-4 pt-2.5" : "px-6 pb-6 pt-3.5"}`}
              >
                <Button
                  size={isCover ? "default" : "lg"}
                  onPress={importModel}
                  label="导入本地模型 (.onnx)"
                  className="gap-2"
                >
                  <Download
                    size={17}
                    color={jadeHorse.darkerBackground}
                    strokeWidth={2.2}
                  />
                </Button>
                <Button
                  variant="outline"
                  size={isCover ? "sm" : "default"}
                  onPress={() =>
                    Linking.openURL("https://github.com/xkeyc/ImmersiveVR")
                  }
                  label="前往 xkeyc/ImmersiveVR 获取权重"
                  className="gap-1.5"
                >
                  <ExternalLink
                    size={14}
                    color={jadeHorse.accent}
                    strokeWidth={2}
                  />
                </Button>
              </CardContent>
            </Card>
          ) : (
            <Card className="w-full max-w-[380px] border-border bg-card/95">
              <CardHeader className={`items-center ${isCover ? "p-4 pb-2" : "p-6 pb-3"}`}>
                <View
                  className={`${
                    isCover ? "mb-2.5 h-11 w-11" : "mb-3.5 h-14 w-14"
                  } items-center justify-center rounded-lg border border-primary/40 bg-secondary`}
                >
                  <Layers
                    size={isCover ? 22 : 26}
                    color={jadeHorse.accent}
                    strokeWidth={1.8}
                  />
                </View>
                <Badge
                  variant="default"
                  label="LOCAL AI · ZERO UPLOAD · 60FPS"
                  className="mb-2 self-center"
                />
                <CardTitle
                  className={`text-center text-jade-50 ${
                    isCover ? "text-lg" : "text-xl"
                  }`}
                >
                  任意照片，瞬变裸眼 3D
                </CardTitle>
                <CardDescription className="mt-1.5 text-center text-muted-foreground">
                  端侧 AI 离线生成立体景深与背景补全{"\n"}
                  直板屏与折叠屏自适应 · 轻倾即现立体视差
                </CardDescription>
              </CardHeader>
              <Separator className="my-1.5 opacity-60" />
              <CardContent className={isCover ? "px-4 pb-4 pt-2.5" : "px-6 pb-6 pt-3.5"}>
                <Button
                  size={isCover ? "default" : "lg"}
                  onPress={pickPhoto}
                  label="从相册选择照片"
                  className="gap-2"
                >
                  <ImagePlus
                    size={18}
                    color={jadeHorse.darkerBackground}
                    strokeWidth={2.2}
                  />
                </Button>
              </CardContent>
            </Card>
          )}
        </View>
      ) : null}

      {/* 3. Studio Chrome (Responsive: Stacked on Bar/Cover, Floating Side Inspector on Fold-Wide/Landscape) */}
      {!isEmpty && chromeVisible ? (
        <View
          pointerEvents="box-none"
          className="flex-1 justify-between"
          style={{
            paddingTop: topPad,
            paddingBottom: botPad,
            paddingHorizontal: sidePad,
          }}
        >
          {/* Minimalist Omarchy Jade Top Bar */}
          <View className="flex-row items-center justify-between">
            <View className="flex-row items-center gap-2 rounded-md border border-border bg-card/85 px-3 py-2">
              <View className="h-2 w-2 rounded-full bg-primary" />
              <Text className="text-xs font-semibold tracking-wide text-jade-50">
                空间壁纸 3D
              </Text>
            </View>

            <View className="flex-row items-center gap-2">
              <Button
                variant="outline"
                size="sm"
                onPress={pickPhoto}
                label="选图"
                className="gap-1.5"
              >
                <Plus size={14} color={jadeHorse.accent} strokeWidth={2.4} />
              </Button>
              {!isFoldWide ? (
                <Button
                  variant={tuneOpen ? "default" : "outline"}
                  size="icon"
                  onPress={() => setTuneOpen((v) => !v)}
                >
                  <SlidersHorizontal
                    size={16}
                    color={
                      tuneOpen
                        ? jadeHorse.darkerBackground
                        : jadeHorse.foreground
                    }
                    strokeWidth={2}
                  />
                </Button>
              ) : null}
            </View>
          </View>

          {/* Bottom Dock (Bar Phone & Cover Screen) vs Right Floating Dock (Fold-Wide & Landscape Bar) */}
          {isSideDock ? (
            <View
              pointerEvents="box-none"
              className="flex-1 flex-row items-end justify-end pt-3"
            >
              <ScrollView
                style={{ flexGrow: 0, width: 340, maxHeight: "100%" }}
                showsVerticalScrollIndicator={false}
                contentContainerStyle={{ gap: 12, paddingTop: 4 }}
              >
                {isFoldWide ? (
                  <>
                    {renderTuneControls(false)}
                    {renderGalleryDock()}
                  </>
                ) : tuneOpen ? (
                  renderTuneControls(true)
                ) : (
                  renderGalleryDock()
                )}
              </ScrollView>
            </View>
          ) : (
            <View
              className="w-full max-w-[440px] self-center pt-2"
              style={{ maxHeight: Math.max(240, height - topPad - botPad - 64) }}
            >
              {tuneOpen ? (
                <ScrollView showsVerticalScrollIndicator={false}>
                  {renderTuneControls(true)}
                </ScrollView>
              ) : (
                renderGalleryDock()
              )}
            </View>
          )}
        </View>
      ) : null}

      {/* 4. Local AI Processing Overlay */}
      {busyMsg ? (
        <View className="absolute inset-0 items-center justify-center bg-popover/85 px-8">
          <Card className="w-full max-w-[300px] items-center border-primary/40 bg-card p-6">
            <ActivityIndicator size="large" color={jadeHorse.accent} />
            <Text className="mt-4 text-sm font-semibold text-jade-50">
              {busyMsg}
            </Text>
            <Text className="mt-1 text-xs text-muted-foreground">
              完全离线处理，照片不会离开设备
            </Text>
          </Card>
        </View>
      ) : null}
    </View>
  );
}

export default function App() {
  return (
    <SafeAreaProvider>
      <SpatialStudioScreen />
    </SafeAreaProvider>
  );
}
