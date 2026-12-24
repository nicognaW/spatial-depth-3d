import React, { useRef, useState } from "react";
import {
  LayoutChangeEvent,
  PanResponder,
  Pressable,
  PressableProps,
  Text,
  TextProps,
  View,
  ViewProps,
} from "react-native";
import { cva, type VariantProps } from "class-variance-authority";
import { cn } from "../../lib/utils";

// === shadcn/ui Button ===
const buttonVariants = cva(
  "flex-row items-center justify-center rounded-md active:opacity-80",
  {
    variants: {
      variant: {
        default: "bg-primary border border-jade-300/40",
        secondary: "bg-secondary border border-border",
        outline: "bg-card/85 border border-border",
        ghost: "bg-transparent",
        destructive: "bg-destructive border border-destructive",
      },
      size: {
        default: "h-11 px-4",
        sm: "h-9 px-3",
        lg: "h-12 px-6",
        icon: "h-9 w-9",
      },
    },
    defaultVariants: {
      variant: "default",
      size: "default",
    },
  }
);

const buttonTextVariants = cva("font-semibold tracking-tight", {
  variants: {
    variant: {
      default: "text-primary-foreground",
      secondary: "text-foreground",
      outline: "text-foreground",
      ghost: "text-foreground",
      destructive: "text-destructive-foreground",
    },
    size: {
      default: "text-sm",
      sm: "text-xs",
      lg: "text-[15px]",
      icon: "text-sm",
    },
  },
  defaultVariants: {
    variant: "default",
    size: "default",
  },
});

export interface ButtonProps
  extends PressableProps,
    VariantProps<typeof buttonVariants> {
  label?: string;
  className?: string;
  textClassName?: string;
  children?: React.ReactNode;
}

export function Button({
  variant,
  size,
  label,
  className,
  textClassName,
  children,
  ...props
}: ButtonProps) {
  return (
    <Pressable
      className={cn(buttonVariants({ variant, size }), className)}
      {...props}
    >
      {children}
      {label ? (
        <Text
          className={cn(buttonTextVariants({ variant, size }), textClassName)}
        >
          {label}
        </Text>
      ) : null}
    </Pressable>
  );
}

// === shadcn/ui Card ===
export function Card({ className, ...props }: ViewProps & { className?: string }) {
  return (
    <View
      className={cn(
        "rounded-lg border border-border bg-card/95",
        className
      )}
      {...props}
    />
  );
}

export function CardHeader({ className, ...props }: ViewProps & { className?: string }) {
  return <View className={cn("p-5 pb-3", className)} {...props} />;
}

export function CardTitle({ className, ...props }: TextProps & { className?: string }) {
  return (
    <Text
      className={cn(
        "text-lg font-semibold tracking-tight text-jade-50",
        className
      )}
      {...props}
    />
  );
}

export function CardDescription({ className, ...props }: TextProps & { className?: string }) {
  return (
    <Text
      className={cn("text-xs leading-5 text-muted-foreground", className)}
      {...props}
    />
  );
}

export function CardContent({ className, ...props }: ViewProps & { className?: string }) {
  return <View className={cn("px-5 pb-5", className)} {...props} />;
}

// === shadcn/ui Badge ===
const badgeVariants = cva(
  "flex-row items-center rounded-sm border px-2 py-0.5 self-start",
  {
    variants: {
      variant: {
        default: "border-primary/40 bg-primary/15",
        secondary: "border-border bg-secondary/90",
        outline: "border-border bg-card/85",
      },
    },
    defaultVariants: {
      variant: "secondary",
    },
  }
);

export function Badge({
  variant,
  label,
  className,
  textClassName,
  children,
}: VariantProps<typeof badgeVariants> & {
  label?: string;
  className?: string;
  textClassName?: string;
  children?: React.ReactNode;
}) {
  return (
    <View className={cn(badgeVariants({ variant }), className)}>
      {children}
      {label ? (
        <Text
          className={cn(
            "text-[10px] font-semibold tracking-wider uppercase",
            variant === "default" ? "text-primary" : "text-jade-200",
            textClassName
          )}
        >
          {label}
        </Text>
      ) : null}
    </View>
  );
}

// === shadcn/ui Separator ===
export function Separator({ className }: { className?: string }) {
  return <View className={cn("h-px w-full bg-border/80", className)} />;
}

// === shadcn/ui Switch ===
export function Switch({
  checked,
  onCheckedChange,
}: {
  checked: boolean;
  onCheckedChange: (next: boolean) => void;
}) {
  return (
    <Pressable
      onPress={() => onCheckedChange(!checked)}
      className={cn(
        "h-6 w-11 rounded-full border p-0.5 justify-center",
        checked
          ? "bg-primary border-jade-300/60 items-end"
          : "bg-secondary border-border items-start"
      )}
    >
      <View
        className={cn(
          "h-4 w-4 rounded-full",
          checked ? "bg-popover" : "bg-jade-200"
        )}
      />
    </Pressable>
  );
}

// === shadcn/ui Slider (Pure RN PanResponder, silky smooth) ===
export function Slider({
  value,
  min = 0.4,
  max = 1.85,
  onValueChange,
  onSlidingComplete,
}: {
  value: number;
  min?: number;
  max?: number;
  onValueChange: (v: number) => void;
  onSlidingComplete?: (v: number) => void;
}) {
  const [width, setWidth] = useState(1);
  const widthRef = useRef(1);
  const latestVal = useRef(value);
  latestVal.current = value;

  const pct = Math.max(0, Math.min(1, (value - min) / (max - min)));

  const computeFromX = (x: number) => {
    const t = Math.max(0, Math.min(1, x / Math.max(1, widthRef.current)));
    return min + t * (max - min);
  };

  const pan = useRef(
    PanResponder.create({
      onStartShouldSetPanResponder: () => true,
      onMoveShouldSetPanResponder: () => true,
      onPanResponderGrant: (ev) => {
        const v = computeFromX(ev.nativeEvent.locationX);
        latestVal.current = v;
        onValueChange(v);
      },
      onPanResponderMove: (ev) => {
        const v = computeFromX(ev.nativeEvent.locationX);
        latestVal.current = v;
        onValueChange(v);
      },
      onPanResponderRelease: () => {
        onSlidingComplete?.(latestVal.current);
      },
      onPanResponderTerminate: () => {
        onSlidingComplete?.(latestVal.current);
      },
    })
  ).current;

  const onLayout = (e: LayoutChangeEvent) => {
    const w = Math.max(1, e.nativeEvent.layout.width);
    widthRef.current = w;
    setWidth(w);
  };

  return (
    <View
      onLayout={onLayout}
      {...pan.panHandlers}
      className="h-8 justify-center"
    >
      <View className="h-1.5 w-full rounded-full bg-secondary border border-border/60 overflow-hidden">
        <View
          style={{ width: `${pct * 100}%` }}
          className="h-full bg-primary rounded-full"
        />
      </View>
      <View
        pointerEvents="none"
        style={{ left: Math.max(0, Math.min(width - 18, pct * width - 9)) }}
        className="absolute h-[18px] w-[18px] rounded-full bg-jade-50 border-2 border-primary"
      />
    </View>
  );
}

// === shadcn/ui Tabs (Segmented Control) ===
export function SegmentedTabs<T extends string>({
  value,
  options,
  onValueChange,
}: {
  value: T;
  options: { value: T; label: string }[];
  onValueChange: (v: T) => void;
}) {
  return (
    <View className="flex-row rounded-md border border-border bg-popover p-1 gap-1">
      {options.map((opt) => {
        const active = opt.value === value;
        return (
          <Pressable
            key={opt.value}
            onPress={() => onValueChange(opt.value)}
            className={cn(
              "flex-1 items-center justify-center rounded-sm py-2",
              active ? "bg-accent border border-primary/35" : "bg-transparent"
            )}
          >
            <Text
              className={cn(
                "text-xs font-semibold",
                active ? "text-jade-50" : "text-muted-foreground"
              )}
            >
              {opt.label}
            </Text>
          </Pressable>
        );
      })}
    </View>
  );
}
