import {
  NativeEventEmitter,
  NativeModules,
  requireNativeComponent,
  type ViewProps,
} from "react-native";

export interface SpatialPhoto {
  id: string;
  title: string;
  createdAt: number;
  width: number;
  height: number;
  thumbUri: string;
  hasThreeLayer?: boolean;
}

export interface SpatialConfigState {
  activePhotoId: string;
  depthStrength: number;
  focusPlane: number;
  twoLayerFill: boolean;
  depthLight: boolean;
  motionMode: "tilt" | "breathe";
}

interface NativeSpatialModule {
  isModelReady(): Promise<boolean>;
  pickAndImportModel(): Promise<boolean>;
  listPhotos(): Promise<SpatialPhoto[]>;
  getConfig(): Promise<SpatialConfigState>;
  updateConfig(patch: Partial<SpatialConfigState>): Promise<SpatialConfigState>;
  selectPhoto(id: string): Promise<void>;
  deletePhoto(id: string): Promise<void>;
  importPhotoFromUri(uri: string): Promise<SpatialPhoto>;
  applyLiveWallpaper(): Promise<boolean>;
  isWallpaperActive(): Promise<boolean>;
  setTouchPeek(active: boolean, nx: number, ny: number): void;
  recenter(): void;
}

export const SpatialEngine: NativeSpatialModule =
  NativeModules.SpatialEngineModule;

export const spatialEvents = SpatialEngine
  ? new NativeEventEmitter(NativeModules.SpatialEngineModule)
  : null;

export interface SpatialPreviewNativeProps extends ViewProps {
  photoId?: string;
  depthStrength?: number;
  twoLayerFill?: boolean;
  depthLight?: boolean;
  motionMode?: "tilt" | "breathe";
}

export const SpatialPreviewView =
  requireNativeComponent<SpatialPreviewNativeProps>("SpatialPreviewView");
