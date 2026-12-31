import QtQuick
import "../.."
import "../../components"

Flow {
    id: root
    readonly property var scopes: ["Tout", "Local", "YouTube", "Audius", "SoundCloud"]
    spacing: 8

    Repeater {
        model: root.scopes
        delegate: Chip {
            required property string modelData
            objectName: "search.chip." + modelData
            text: modelData
            checked: pulse.search.scope === modelData
            onClicked: pulse.search.setScope(modelData)
        }
    }
}
