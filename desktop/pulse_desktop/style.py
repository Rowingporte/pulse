from dataclasses import dataclass


@dataclass(frozen=True)
class Theme:
    key: str
    label: str
    bg: str
    surface: str
    high: str
    hover: str
    line: str
    accent: str
    accent_hover: str
    on_accent: str
    heart: str
    text: str
    muted: str
    r_button: int
    r_input: int
    r_item: int
    r_play: int
    grayscale_logo: bool
    sidebar_selected_text: str


THEMES = {
    "violet": Theme("violet", "Violet", "#0B0B12", "#14141F", "#1E1E2D", "#2a2a40", "#22223a", "#8B5CF6", "#9d77f8", "#FFFFFF", "#FB7185",
                    "#F4F4F8", "#A3A3B8", 14, 16, 8, 22, False, "#8B5CF6"),
    "mono": Theme("mono", "Noir & blanc", "#000000", "#000000", "#1f1f1f", "#2b2b2b", "#262626", "#FFFFFF", "#d9d9d9", "#000000", "#FFFFFF",
                  "#FFFFFF", "#9a9a9a", 3, 4, 3, 22, True, "#FFFFFF"),
}

DEFAULT_THEME = "violet"
_current = THEMES[DEFAULT_THEME]


def current() -> Theme:
    return _current


def set_current(key: str) -> Theme:
    global _current
    _current = THEMES.get(key, THEMES[DEFAULT_THEME])
    return _current


def qss(t: Theme) -> str:
    return f"""
* {{ color: {t.text}; font-size: 13px; }}
QMainWindow, QWidget#root {{ background: {t.bg}; }}
QWidget {{ background: transparent; }}
QWidget#sidebarBox {{ background: {t.surface}; border-right: 1px solid {t.line}; }}
QLabel#brand {{ padding: 14px 16px 6px 16px; background: {t.surface}; }}
QLabel#cover {{ background: {t.high}; border-radius: {t.r_item}px; }}
QListWidget#sidebar {{ background: {t.surface}; border: none; padding: 8px; outline: none; min-width: 190px; max-width: 220px; }}
QListWidget#sidebar::item {{ padding: 8px 10px; border-radius: {t.r_item}px; color: {t.muted}; }}
QListWidget#sidebar::item:selected {{ background: {t.high}; color: {t.sidebar_selected_text}; }}
QListWidget#sidebar::item:hover {{ background: {t.high}; }}
QLineEdit {{ background: {t.high}; border: 1px solid {t.line}; border-radius: {t.r_input}px; padding: 7px 14px; selection-background-color: {t.accent}; selection-color: {t.on_accent}; }}
QLineEdit:focus {{ border: 1px solid {t.accent}; }}
QComboBox {{ background: {t.high}; border-radius: {t.r_item}px; padding: 5px 10px; }}
QComboBox QAbstractItemView {{ background: {t.surface}; selection-background-color: {t.high}; }}
QTableWidget {{ background: transparent; border: none; gridline-color: transparent; outline: none; alternate-background-color: transparent; }}
QTableWidget::item {{ padding: 4px 8px; border-radius: {t.r_item}px; }}
QTableWidget::item:selected {{ background: {t.high}; }}
QHeaderView::section {{ background: transparent; color: {t.muted}; border: none; padding: 6px 8px; font-weight: 600; }}
QPushButton {{ background: {t.high}; border: none; border-radius: {t.r_button}px; padding: 7px 16px; font-weight: 600; }}
QPushButton:hover {{ background: {t.hover}; }}
QDialog {{ background: {t.bg}; }}
QCheckBox::indicator {{ width: 15px; height: 15px; border: 2px solid {t.muted}; border-radius: 4px; }}
QCheckBox::indicator:checked {{ background: {t.accent}; border-color: {t.accent}; }}
QPushButton#choice:checked {{ background: {t.accent}; color: {t.on_accent}; }}
QPushButton#primary {{ background: {t.accent}; color: {t.on_accent}; }}
QPushButton#primary:hover {{ background: {t.accent_hover}; }}
QPushButton#icon {{ background: transparent; padding: 4px 8px; font-size: 18px; border-radius: {t.r_input}px; }}
QPushButton#icon:hover {{ background: {t.high}; }}
QPushButton#icon:checked {{ color: {t.accent}; }}
QPushButton#play {{ background: {t.accent}; color: {t.on_accent}; border-radius: {t.r_play}px; min-width: 44px; max-width: 44px; min-height: 44px; max-height: 44px; font-size: 20px; padding: 0; }}
QFrame#bar {{ background: {t.surface}; border-top: 1px solid {t.line}; }}
QDockWidget {{ titlebar-close-icon: none; }}
QDockWidget::title {{ background: {t.surface}; padding: 8px; }}
QListWidget#queue {{ background: {t.surface}; border: none; outline: none; }}
QListWidget#queue::item {{ padding: 6px; border-radius: {t.r_item}px; }}
QListWidget#queue::item:selected {{ background: {t.high}; }}
QSlider::groove:horizontal {{ height: 4px; background: {t.high}; border-radius: 2px; }}
QSlider::sub-page:horizontal {{ background: {t.accent}; border-radius: 2px; }}
QSlider::handle:horizontal {{ background: white; width: 12px; height: 12px; margin: -4px 0; border-radius: 6px; }}
QMenu {{ background: {t.surface}; border: 1px solid {t.high}; padding: 4px; }}
QMenu::item {{ padding: 6px 18px; border-radius: {t.r_item}px; }}
QMenu::item:selected {{ background: {t.high}; }}
QLabel#muted {{ color: {t.muted}; }}
QLabel#h1 {{ font-size: 26px; font-weight: 800; }}
QScrollBar:vertical {{ background: transparent; width: 10px; margin: 0; }}
QScrollBar::handle:vertical {{ background: {t.hover}; border-radius: 5px; min-height: 30px; }}
QScrollBar::add-line:vertical, QScrollBar::sub-line:vertical {{ height: 0; }}
QScrollBar::add-page:vertical, QScrollBar::sub-page:vertical {{ background: transparent; }}
QToolTip {{ background: {t.high}; color: {t.text}; border: none; }}
"""


MUTED = THEMES[DEFAULT_THEME].muted
VIOLET = THEMES[DEFAULT_THEME].accent
QSS = qss(THEMES[DEFAULT_THEME])
