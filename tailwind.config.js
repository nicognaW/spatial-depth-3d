/** @type {import('tailwindcss').Config} */
module.exports = {
  content: ["./App.{js,jsx,ts,tsx}", "./src/**/*.{js,jsx,ts,tsx}"],
  presets: [require("nativewind/preset")],
  theme: {
    extend: {
      colors: {
        // Omarchy Jade Horse (github.com/dhh/omarchy-jade-horse-theme) mapped to shadcn/ui tokens
        background: "#142620",
        foreground: "#dfede5",
        card: {
          DEFAULT: "#0f1e19",
          foreground: "#dfede5",
        },
        popover: {
          DEFAULT: "#0a1713",
          foreground: "#f0faf4",
        },
        primary: {
          DEFAULT: "#8bcbb1",
          foreground: "#0a1713",
        },
        secondary: {
          DEFAULT: "#203b31",
          foreground: "#bed6c9",
        },
        muted: {
          DEFAULT: "#203b31",
          foreground: "#91ad9f",
        },
        accent: {
          DEFAULT: "#2b5147",
          foreground: "#f0faf4",
        },
        destructive: {
          DEFAULT: "#d88d91",
          foreground: "#0a1713",
        },
        border: "#2b5147",
        input: "#2b5147",
        ring: "#8bcbb1",
        jade: {
          50: "#f0faf4",
          100: "#dfede5",
          200: "#bed6c9",
          300: "#a7dfc5",
          400: "#8bcbb1",
          500: "#86c7c5",
          600: "#64887b",
          700: "#2b5147",
          800: "#203b31",
          900: "#142620",
          950: "#0f1e19",
          975: "#0a1713",
        },
        gold: "#c5cc91",
        cinnabar: "#d88d91",
      },
      borderRadius: {
        lg: "14px",
        md: "10px",
        sm: "8px",
      },
    },
  },
  plugins: [],
};
