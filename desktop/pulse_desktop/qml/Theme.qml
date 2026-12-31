pragma Singleton
import QtQuick

QtObject {
    id: theme

    property QtObject source: null
    readonly property int colorDuration: 900

    readonly property color black: "#000000"
    readonly property color text: "#FFFFFF"
    readonly property color textSecondary: "#99FFFFFF"
    readonly property color textTertiary: "#66FFFFFF"
    readonly property color separator: "#1AFFFFFF"
    readonly property color hover: "#14FFFFFF"
    readonly property color pressed: "#24FFFFFF"
    readonly property color selection: "#2EFFFFFF"
    readonly property color surface: "#1C1C1E"
    readonly property color surfaceRaised: "#2C2C2E"
    readonly property color heart: "#FF375F"
    readonly property color danger: "#FF453A"

    property color accent: "#B79BFF"
    property color accentText: "#000000"
    property color bgTop: "#2A1F4D"
    property color bgBottom: "#06050B"

    function tint(c, alpha) { return Qt.rgba(c.r, c.g, c.b, alpha) }

    readonly property int spacingXs: 4
    readonly property int spacingS: 8
    readonly property int spacingM: 12
    readonly property int spacingL: 20
    readonly property int spacingXl: 32

    readonly property int radiusS: 10
    readonly property int radiusM: 14
    readonly property int radiusL: 22
    readonly property int radiusBar: 18

    readonly property int fontTitle: 34
    readonly property int fontHeading: 22
    readonly property int fontBody: 15
    readonly property int fontSmall: 13
    readonly property int fontTiny: 11

    readonly property int durationFast: 150
    readonly property int durationView: 220
    readonly property int durationPanel: 300

    readonly property int sidebarWidth: 232
    readonly property int barHeight: 76
    readonly property int barMargin: 12
    readonly property int rowHeight: 56
    readonly property int cardSize: 168

    readonly property string fontFamily: {
        const families = Qt.fontFamilies()
        for (const name of ["Inter", "SF Pro Text", "Segoe UI", "Noto Sans", "DejaVu Sans"])
            if (families.indexOf(name) >= 0)
                return name
        return "sans-serif"
    }
}
