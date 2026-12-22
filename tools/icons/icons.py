# Источник правды для значков Glass FM.
#
# Стиль «двухтоновое стекло»: сетка 24×24, живое поле 2–22, линия 1.85 со скруглёнными
# концами и стыками, плюс мягкая заливка главной формы (прозрачность SOFT) — она берёт тот же
# цвет, что и линия (Icon(tint=…) красит весь значок, сохраняя прозрачность), поэтому значок
# одинаково хорош в тёмной и светлой теме и в цвете акцента. Мелкие детали — сплошной заливкой.
#
# Генерирует Kotlin (ImageVector) и SVG-лист для проверки глазами:
#   python3 tools/icons/icons.py core/designsystem/src/main/kotlin/app/glassfm/core/designsystem/GlassIcons.kt
# Посмотреть отрисовку Compose: tools/ui-preview/run.sh icons icons-light
import math

LINE, SOLID, SOFT = "line", "solid", "soft"
STROKE = 1.85
SOFT_ALPHA = 0.24


def f(v):
    s = f"{v:.2f}".rstrip("0").rstrip(".")
    return "0" if s in ("-0", "") else s


def C(cx, cy, r):
    """Окружность."""
    return f"M{f(cx - r)} {f(cy)} a{f(r)} {f(r)} 0 1 0 {f(2 * r)} 0 a{f(r)} {f(r)} 0 1 0 {f(-2 * r)} 0 Z"


def RR(x, y, w, h, r):
    """Прямоугольник со скруглением r."""
    r = min(r, w / 2, h / 2)
    return (f"M{f(x + r)} {f(y)} H{f(x + w - r)} a{f(r)} {f(r)} 0 0 1 {f(r)} {f(r)} V{f(y + h - r)} "
            f"a{f(r)} {f(r)} 0 0 1 {f(-r)} {f(r)} H{f(x + r)} a{f(r)} {f(r)} 0 0 1 {f(-r)} {f(-r)} V{f(y + r)} "
            f"a{f(r)} {f(r)} 0 0 1 {f(r)} {f(-r)} Z")


def DOT(cx, cy, r=1.15):
    return (C(cx, cy, r), SOLID)


def gear(cx, cy, outer, inner, teeth, top=0.38):
    """Шестерня: зубцы с плоской вершиной (доля [top] шага) и скатами."""
    pts = []
    step = 2 * math.pi / teeth
    for k in range(teeth):
        a = k * step - math.pi / 2
        for frac, r in ((0.0, inner), (0.18, outer), (0.18 + top, outer), (0.36 + top, inner)):
            ang = a + frac * step
            pts.append((cx + r * math.cos(ang), cy + r * math.sin(ang)))
    return "M" + " L".join(f"{f(x)} {f(y)}" for x, y in pts) + " Z"


def star(cx, cy, ro, ri, n=5, rot=-90):
    pts = []
    for k in range(2 * n):
        r = ro if k % 2 == 0 else ri
        ang = math.radians(rot + k * 180 / n)
        pts.append((cx + r * math.cos(ang), cy + r * math.sin(ang)))
    return "M" + " L".join(f"{f(x)} {f(y)}" for x, y in pts) + " Z"


def sparkle(cx, cy, r, waist=0.22):
    """Четырёхлучевая искра с вогнутыми гранями."""
    w = r * waist
    return (f"M{f(cx)} {f(cy - r)} Q{f(cx + w)} {f(cy - w)} {f(cx + r)} {f(cy)} Q{f(cx + w)} {f(cy + w)} {f(cx)} {f(cy + r)} "
            f"Q{f(cx - w)} {f(cy + w)} {f(cx - r)} {f(cy)} Q{f(cx - w)} {f(cy - w)} {f(cx)} {f(cy - r)} Z")


# Каждый символ задаётся в оптической сетке 24 dp. Отдельные заливки
# позволяют рисовать узкие блики, не утолщая внешний контур.
def stroke(d):
    return (d, LINE)


def soft(d):
    return (d, SOFT)


def solid(d):
    return (d, SOLID)


def glass(d, detail=""):
    return [soft(d), stroke(d + (" " + detail if detail else ""))]


def document(detail=""):
    return [soft(PAGE), solid(CORNER), stroke(PAGE + " " + FOLD + " " + detail)]


PANEL = RR(2.5, 3.5, 19, 17, 4)
FOLDER = "M2.5 8 Q2.5 4.2 6.3 4.2 H9 Q10.5 4.2 11.5 5.6 L12.6 7 H18 Q21.5 7 21.5 10.5 V16.5 Q21.5 20 18 20 H6 Q2.5 20 2.5 16.5 Z"
POCKET = "M2.5 11 H10 Q11.5 11 12.7 10 H21.5 V16.5 Q21.5 20 18 20 H6 Q2.5 20 2.5 16.5 Z"
PAGE = "M5 6.5 Q5 2.5 9 2.5 H14.3 L20 8.2 V17.5 Q20 21.5 16 21.5 H9 Q5 21.5 5 17.5 Z"
FOLD = "M14 3 V6 Q14 8.5 16.5 8.5 H19.5"
CORNER = FOLD + " Z"
EYE = "M2 12 Q6 5.3 12 5.3 Q18 5.3 22 12 Q18 18.7 12 18.7 Q6 18.7 2 12 Z"
SHIELD = "M12 2.4 Q15.6 5 20.1 5.4 V10.5 Q20 18 12 21.6 Q4 18 3.9 10.5 V5.4 Q8.4 5 12 2.4 Z"
BIN = "M5.1 6.8 L6 18 Q6.2 21 9.1 21 H14.9 Q17.8 21 18 18 L18.9 6.8 Z"
ALERT = "M9.9 4.3 Q12 0.8 14.1 4.3 L21.5 17.1 Q23.2 20.7 19 20.7 H5 Q0.8 20.7 2.5 17.1 Z"
LID = RR(2.7, 3.5, 18.6, 5.3, 1.9)
BIN_BASE = "M4.2 9 V17 Q4.2 20.5 7.7 20.5 H16.3 Q19.8 20.5 19.8 17 V9"
CUBE = "M12 2.5 L20.5 7.2 V16.8 L12 21.5 L3.5 16.8 V7.2 Z"
PHONE = RR(5.7, 2.3, 12.6, 19.4, 3.5)
SD = "M4.7 8 L10 2.7 H16.2 Q19.3 2.7 19.3 5.8 V18.2 Q19.3 21.3 16.2 21.3 H7.8 Q4.7 21.3 4.7 18.2 Z"
CAMERA = "M3 10 Q3 6.6 6.4 6.6 H7.7 L9.4 4 H14.6 L16.3 6.6 H17.6 Q21 6.6 21 10 V16.4 Q21 20 17.4 20 H6.6 Q3 20 3 16.4 Z"
SHARE = " ".join([C(6, 12, 2.9), C(17.8, 5.5, 2.9), C(17.8, 18.5, 2.9)])
GEAR = gear(12, 12, 9.7, 7.4, 7, top=0.32)
MOON = "M20.8 14.2 A9 9 0 1 1 9.8 3.2 A7.2 7.2 0 0 0 20.8 14.2 Z"
LOCK = RR(4, 10, 16, 11.2, 3.4)
SAVE = "M3.3 6.6 Q3.3 3.3 6.6 3.3 H15.8 L20.7 8.2 V17.4 Q20.7 20.7 17.4 20.7 H6.6 Q3.3 20.7 3.3 17.4 Z"
PLAY = "M7 5.9 Q7 3.2 9.5 4.6 L20 10.6 Q22.2 12 20 13.4 L9.5 19.4 Q7 20.8 7 18.1 Z"
PALETTE = "M11.6 21.3 A9.3 9.3 0 1 1 21.3 12 Q21 15.8 17.5 15.8 H14 Q11.6 15.8 13.1 18.4 Q14.4 21.3 11.6 21.3 Z"

ICONS = {
    "Menu": ("Места", [soft("M6 4 H9 V20 H6 Q3 20 3 17 V7 Q3 4 6 4 Z"),
                        stroke(PANEL + " M9 4 V20 M5.5 8 H6 M5.5 12 H6")]),
    "Back": ("Назад", [stroke("M20 12 H4 M11 5 L4 12 L11 19")]),
    "Forward": ("Вперёд", [stroke("M4 12 H20 M13 5 L20 12 L13 19")]),
    "Up": ("На уровень выше", [stroke("M12 20 V4 M5 11 L12 4 L19 11")]),
    "Chevron": ("Дальше", [stroke("M9.5 6.8 L14.7 12 L9.5 17.2")]),
    "Expand": ("Развернуть", [stroke("M6 9 L12 15 L18 9")]),
    "Collapse": ("Свернуть", [stroke("M6 15 L12 9 L18 15")]),
    "Close": ("Закрыть", [stroke("M6 6 L18 18 M6 18 L18 6")]),
    "Done": ("Готово", [stroke("M4.4 12.3 L9.6 17.5 L20 6.8")]),
    "More": ("Ещё", [DOT(x, 12, 1.85) for x in (5, 12, 19)]),
    "Plus": ("Создать", [stroke("M12 4 V20 M4 12 H20")]),
    "Search": ("Поиск", glass(C(10.4, 10.4, 7.35), "M15.8 15.8 L21 21") + [stroke("M6.9 10.1 Q7 8.1 9 7.2")]),
    "Filter": ("Фильтр", glass("M3 5 H21 L14.1 13 V18.1 L9.9 20.5 V13 Z", "M7 9 H17")),
    "Refresh": ("Обновить", [stroke("M20.5 8.7 A9 9 0 0 0 4 8 M20.5 3.5 V8.7 H15.3 M3.5 15.3 A9 9 0 0 0 20 16 M3.5 20.5 V15.3 H8.7")]),
    "Undo": ("Отменить", [stroke("M9 4.5 L3.5 10 L9 15.5 M4.5 10 H14 Q20.5 10 20.5 16.5 V19")]),
    "Redo": ("Повторить", [stroke("M15 4.5 L20.5 10 L15 15.5 M19.5 10 H10 Q3.5 10 3.5 16.5 V19")]),
    "Folder": ("Папка", [soft(POCKET), stroke(FOLDER + " M3 11 H10 Q11.5 11 12.7 10 H21")]),
    "FolderPlus": ("Новая папка", [soft(POCKET), stroke(FOLDER + " M12 10 V16.5 M8.75 13.25 H15.25")]),
    "File": ("Файл", document()),
    "FilePlus": ("Новый файл", document("M12.5 11 V17.5 M9.25 14.25 H15.75")),
    "Document": ("Документ", document("M9 12.4 H16 M9 16.3 H13.5")),
    "Copy": ("Копировать", glass(RR(8, 8, 13.3, 13.3, 3.6), "M5 15.5 Q2.7 15.1 2.7 12 V6.3 Q2.7 2.7 6.3 2.7 H12 Q15.1 2.7 15.5 5")),
    "Cut": ("Вырезать", glass(C(6, 6, 3.1) + " " + C(6, 18, 3.1), "M8.5 16.1 L21 4 M8.5 7.9 L12.7 12 M16 15 L21 20")),
    "Paste": ("Вставить", glass(RR(8, 2.5, 8, 4.8, 2), "M8 4.6 H7 Q4.2 4.6 4.2 8 V18 Q4.2 21.5 7.7 21.5 H16.3 Q19.8 21.5 19.8 18 V8 Q19.8 4.6 16 4.6 M9 12 H15 M9 16 H13")),
    "Trash": ("Удалить", glass(BIN, "M3 6.8 H21 M8.6 6 V5 Q8.6 2.8 10.8 2.8 H13.2 Q15.4 2.8 15.4 5 V6 M10 11 V16.5 M14 11 V16.5")),
    "Restore": ("Восстановить", [soft(C(12, 12, 9)), stroke("M3 8.8 A9 9 0 1 1 3.5 15.5 M3 3.6 V8.8 H8.3 M12 7 V12 L15.5 14.2")]),
    "Edit": ("Переименовать", glass("M4 15.4 L15.8 3.6 Q17.8 1.6 20 3.8 Q22.2 6 20.2 8 L8.4 19.8 L3 21 Z", "M13.4 6 L17.7 10.3 M13.5 20.5 H21")),
    "Share": ("Поделиться", glass(SHARE, "M8.5 10.5 L15.2 6.8 M8.5 13.5 L15.2 17.2")),
    "Info": ("Свойства", glass(C(12, 12, 9.4), "M10.5 11 H12 V16.7 M10.3 16.7 H13.7") + [DOT(12, 7.4, 1.3)]),
    "Warning": ("Внимание", glass(ALERT, "M12 9 V13.2") + [DOT(12, 17, 1.2)]),
    "Archive": ("Сжать", glass(LID, BIN_BASE + " M9.2 13.2 H14.8")),
    "Extract": ("Распаковать", glass(LID, BIN_BASE + " M12 17.6 V11.7 M9.4 14.3 L12 11.7 L14.6 14.3")),
    "Tab": ("Вкладка", glass(RR(7.5, 3, 13.8, 14, 3.5), "M3 7.5 V17.3 Q3 21 6.7 21 H16 M11.6 10 H17.2 M14.4 7.2 V12.8")),
    "Split": ("Разделить окно", [soft(RR(3, 4, 7.1, 16, 2.7)), stroke(RR(3, 4, 7.1, 16, 2.7) + " " + RR(13.9, 4, 7.1, 16, 2.7))]),
    "ToPane": ("В другую панель", glass(RR(14, 3.5, 7.5, 17, 2.5), "M2.5 12 H10.4 M7 8.5 L10.5 12 L7 15.5")),
    "Grid": ("Плитка", [soft(RR(3, 3, 7, 7, 2.2) + " " + RR(14, 14, 7, 7, 2.2)),
                        stroke(" ".join(RR(x, y, 7, 7, 2.2) for x in (3, 14) for y in (3, 14)))]),
    "List": ("Список", [stroke("M10 5.5 H21 M10 12 H21 M10 18.5 H18")] + [solid(RR(3, y, 3.7, 3.7, 1.25)) for y in (3.65, 10.15, 16.65)]),
    "Rows": ("Подробно", [soft(RR(3, 4, 18, 4, 1.5)), stroke(RR(3, 4, 18, 4, 1.5) + " M3 12 H13 M17.5 12 H21 M3 16 H13 M17.5 16 H21 M3 20 H13 M17.5 20 H21")]),
    "Sort": ("Сортировка", [stroke("M3 5 H12 M3 11 H10 M3 17 H7 M17.5 4 V20 M13.5 16 L17.5 20 L21.5 16")]),
    "Eye": ("Показать скрытые", glass(EYE) + [solid(C(12, 12, 3.4))]),
    "EyeOff": ("Скрыть скрытые", [soft(EYE), stroke("M3 3 L21 21 M6.2 7 Q3.6 8.6 2 12 Q6 19 12 19 Q14.5 19 16.5 18 M10.5 5.2 Q17.6 4.3 22 12 Q21.2 14 19.6 15.4 M9.6 9.6 A3.4 3.4 0 0 0 14.4 14.4")]),
    "Star": ("Избранное", glass(star(12, 12.7, 10.3, 5.3))),
    "Phone": ("Память устройства", glass(PHONE, "M10 18.3 H14 M10.6 3 H13.4")),
    "SdCard": ("SD-карта", glass(SD, "M9.3 8 V10 M12.4 6.2 V10 M15.5 6.2 V10 M9.3 17.1 H14.7")),
    "Usb": ("USB", [stroke("M12 3 V17 M9.3 5.7 L12 3 L14.7 5.7 M12 14 L6 10.5 V7.7 M12 11.3 L18 8 V6.1"),
                      DOT(12, 19, 2.6), solid(RR(4.2, 5.1, 3.6, 3.6, 0.75)), DOT(18, 5.4, 1.9)]),
    "Drive": ("Диск", glass(RR(2.2, 11.5, 19.6, 8.2, 3.2), "M2.5 13 L5.4 6.5 Q6.3 4.3 8.5 4.3 H15.5 Q17.7 4.3 18.6 6.5 L21.5 13 M12.5 15.5 H17.3") + [DOT(6.8, 15.5)]),
    "Download": ("Загрузки", [soft(RR(3, 14.5, 18, 6, 2.5)), stroke("M12 3 V15 M7 10 L12 15 L17 10 M3 14.5 V17 Q3 20.5 6.5 20.5 H17.5 Q21 20.5 21 17 V14.5")]),
    "Camera": ("Камера", glass(CAMERA, C(12, 12.8, 3.8)) + [DOT(17.8, 9.8, 0.95)]),
    "Image": ("Изображения", glass(PANEL, "M3.5 18 L8 12.9 Q9.5 11.3 11.1 13 L15.5 17.4 M14.3 16 L16.7 13.3 Q18 11.9 19.4 13.3 L21.4 15.6") + [DOT(15.6, 8.7, 1.9)]),
    "Video": ("Видео", glass(RR(2.3, 4.2, 19.4, 15.6, 4.2)) + [solid("M9.5 9.1 Q9.5 8 10.6 8.6 L15.6 11.4 Q16.5 12 15.6 12.6 L10.6 15.4 Q9.5 16 9.5 14.9 Z")]),
    "Music": ("Аудио", [soft("M9 5 L20 3 V7 L9 9 Z"), stroke("M9 18 V5.5 L20 3.2 V16 M9 9 L20 6.7"), DOT(6.3, 17.7, 3.2), DOT(17.3, 15.7, 3.2)]),
    "Package": ("Приложения", [soft("M12 12 L20.5 7.2 V16.8 L12 21.5 Z"), stroke(CUBE + " M3.5 7.2 L12 12 L20.5 7.2 M12 12 V21.5 M7.75 4.8 L16.25 9.6 V13")]),
    "Clock": ("Недавние", glass(C(12, 12, 9.4), "M12 6.5 V12 L16.5 14.4")),
    "SelectAll": ("Выделить всё", [soft(RR(3, 3, 18, 18, 4)), stroke("M3 8 V6.5 Q3 3 6.5 3 H8 M16 3 H17.5 Q21 3 21 6.5 V8 M21 16 V17.5 Q21 21 17.5 21 H16 M8 21 H6.5 Q3 21 3 17.5 V16 M7.5 12 L10.5 15 L16.5 9")]),
    "Invert": ("Обратить выделение", [stroke("M3 7.5 H20.5 L16 3 M21 16.5 H3.5 L8 21 M3 7.5 L8 12.5 M21 16.5 L16 11.5")]),
    "Settings": ("Настройки", glass(GEAR, C(12, 12, 3.3))),
    "Chart": ("Анализ", glass("M13.8 2.8 Q20.9 3.1 21.2 10.2 H13.8 Z", "M20.6 13.7 A9 9 0 1 1 10.3 3.4 V13.7 Z")),
    "OpenWith": ("Открыть с помощью", [soft(RR(3, 6, 15, 15, 3.8)), stroke("M13.5 3 H21 V10.5 M21 3 L10.5 13.5 M18 14 V17 Q18 21 14 21 H7 Q3 21 3 17 V10 Q3 6 7 6 H10")]),
    "Link": ("Путь", [stroke("M10 6.6 L12 4.6 A5.3 5.3 0 0 1 19.5 12.1 L16.2 15.4 Q13.4 18.1 10.2 15.5 M14 17.4 L12 19.4 A5.3 5.3 0 0 1 4.5 11.9 L7.8 8.6 Q10.6 5.9 13.8 8.5")]),
    "Code": ("Код", [stroke("M7 7.3 L2.3 12 L7 16.7 M17 7.3 L21.7 12 L17 16.7 M14.1 4 L9.9 20")]),
    "Lock": ("Защищено", glass(LOCK, "M7.6 10 V7.3 A4.4 4.4 0 0 1 16.4 7.3 V10 M12 14.4 V17.2") + [DOT(12, 14.5, 1.5)]),
    "Shield": ("Доступ", glass(SHIELD, "M8.5 12 L11 14.5 L16 9.5")),
    "Pin": ("Ярлык", glass("M7.5 3.5 H16.5 L15.8 10 L19 13.4 V15 H5 V13.4 L8.2 10 Z", "M12 15 V21 M6.6 3.5 H17.4")),
    "Server": ("Сеть", glass(RR(2.5, 3, 19, 7.2, 3) + " " + RR(2.5, 13.8, 19, 7.2, 3), "M12 6.6 H17 M12 17.4 H17") + [DOT(7, 6.6, 1.3), DOT(7, 17.4, 1.3)]),
    "Radar": ("Найти в сети", [soft("M12 12 V2.5 A9.5 9.5 0 0 1 19 5.5 Z"), stroke(C(12, 12, 9.5) + " M16.7 13.7 A5 5 0 1 1 10.1 7.4 M12 12 L18.7 5.3"), DOT(12, 12, 1.65)]),
    "Hash": ("Контрольные суммы", [stroke("M4 8 H21 M3 16 H20 M10 3 L7 21 M17 3 L14 21")]),
    "Locate": ("Показать в папке", glass(C(12, 12, 7.7), "M12 2 V5 M12 19 V22 M2 12 H5 M19 12 H22") + [DOT(12, 12, 2.8)]),
    "Text": ("Текст", [stroke("M4 8 V4.5 H20 V8 M12 5 V19.5 M8.7 19.5 H15.3")]),
    "Wrap": ("Перенос строк", [stroke("M3 5 H21 M3 11 H17 A3.5 3.5 0 0 1 17 18 H11 L14 15 M11 18 L14 21 M3 17 H6")]),
    "Save": ("Сохранить", [soft(SAVE), stroke(SAVE + " M8 3.5 V9 H15.5 V3.5 M7.6 20.5 V16 Q7.6 13.7 10 13.7 H14 Q16.4 13.7 16.4 16 V20.5")]),
    "Keyboard": ("Клавиши", glass(RR(2.1, 4.7, 19.8, 14.6, 3.7), "M8.2 15.5 H15.8") + [DOT(x, y, 0.9) for x in (6, 10, 14, 18) for y in (8.7, 12)]),
    "Sun": ("Светлая тема", glass(C(12, 12, 4.5), "M12 2 V3.4 M12 20.6 V22 M2 12 H3.4 M20.6 12 H22 M5 5 L6.1 6.1 M17.9 17.9 L19 19 M5 19 L6.1 17.9 M17.9 6.1 L19 5")),
    "Moon": ("Тёмная тема", glass(MOON) + [solid(sparkle(16.9, 6.2, 3.2))]),
    "Play": ("Воспроизвести", [solid(PLAY)]),
    "SkipNext": ("Следующий", [solid("M4 6 Q4 3.5 6 4.9 L14.9 10.7 Q16.9 12 14.9 13.3 L6 19.1 Q4 20.5 4 18 Z"), solid(RR(17.6, 4.3, 2.6, 15.4, 1.3))]),
    "SkipPrev": ("Предыдущий", [solid("M20 6 Q20 3.5 18 4.9 L9.1 10.7 Q7.1 12 9.1 13.3 L18 19.1 Q20 20.5 20 18 Z"), solid(RR(3.8, 4.3, 2.6, 15.4, 1.3))]),
    "Pause": ("Пауза", [solid(RR(5.4, 4, 4.9, 16, 1.9) + " " + RR(13.7, 4, 4.9, 16, 1.9))]),
    "Sparkles": ("Блик", [solid(sparkle(10, 13.5, 9.2, waist=0.16)), solid(sparkle(18.3, 5.6, 4.5))]),
    "Palette": ("Оформление", glass(PALETTE) + [DOT(7, 11.8, 1.45), DOT(10.3, 7.6, 1.45), DOT(15.4, 8.1, 1.45), DOT(17.7, 12, 1.3)]),
    "Transfer": ("Операции", [stroke("M7 20 V4 M3 8 L7 4 L11 8 M17 4 V20 M13 16 L17 20 L21 16")]),
    "Wave": ("Аудиодорожка", [solid(RR(x - 1.2, 12 - h / 2, 2.4, h, 1.2)) for x, h in zip((3.6, 7.8, 12, 16.2, 20.4), (6, 13, 20, 10, 6))]),
    "TextFile": ("Текстовый файл", [stroke("M5 6 H19 M5 10.5 H16 M5 15 H19 M5 19.5 H12")]),
    "Table": ("Таблица", glass(PANEL, "M3 9 H21 M3 14.6 H21 M9.2 9 V20")),
    "Wifi": ("Wi-Fi", [stroke("M2 8 Q12 -0.5 22 8 M5.4 12 Q12 6.4 18.6 12 M8.7 16 Q12 13.1 15.3 16"), DOT(12, 19.5, 1.6)]),
    "Home": ("Домой", glass("M3.5 10 L12 2.5 L20.5 10 V17.5 Q20.5 21 17 21 H7 Q3.5 21 3.5 17.5 Z", "M10 20.5 V14.5 H14 V20.5")),
}


def kotlin():
    out = ['package app.glassfm.core.designsystem', '',
           'import androidx.compose.ui.graphics.Color',
           'import androidx.compose.ui.graphics.SolidColor',
           'import androidx.compose.ui.graphics.StrokeCap',
           'import androidx.compose.ui.graphics.StrokeJoin',
           'import androidx.compose.ui.graphics.vector.ImageVector',
           'import androidx.compose.ui.graphics.vector.addPathNodes',
           'import androidx.compose.ui.unit.dp', '',
           '/*',
           ' * Значки Glass FM: двухтоновые — линия 1.85 со скруглёнными концами и мягкая заливка',
           f' * главной формы ({int(SOFT_ALPHA * 100)}% того же цвета); мелкие детали — сплошные. 24×24.',
           ' * Сгенерировано из tools/icons/icons.py (там же SVG-лист) — правьте там.',
           ' */', '',
           'private const val LINE = 0',
           'private const val SOLID = 1',
           'private const val SOFT = 2', '',
           'private fun icon(name: String, vararg parts: Pair<String, Int>): ImageVector {',
           '    val b = ImageVector.Builder(name = name, defaultWidth = 24.dp, defaultHeight = 24.dp, viewportWidth = 24f, viewportHeight = 24f)',
           '    for ((d, kind) in parts) {',
           '        when (kind) {',
           '            SOLID -> b.addPath(pathData = addPathNodes(d), fill = SolidColor(Color.Black))',
           f'            SOFT -> b.addPath(pathData = addPathNodes(d), fill = SolidColor(Color.Black), fillAlpha = {SOFT_ALPHA}f)',
           '            else -> b.addPath(',
           '                pathData = addPathNodes(d),',
           '                stroke = SolidColor(Color.Black),',
           f'                strokeLineWidth = {STROKE}f,',
           '                strokeLineCap = StrokeCap.Round,',
           '                strokeLineJoin = StrokeJoin.Round,',
           '            )',
           '        }',
           '    }',
           '    return b.build()',
           '}', '',
           'object GlassIcons {']
    kinds = {LINE: "LINE", SOLID: "SOLID", SOFT: "SOFT"}
    for name, (desc, parts) in ICONS.items():
        args = ", ".join(f'"{p}" to {kinds[k]}' for p, k in parts)
        out.append(f'    /** {desc}. */')
        out.append(f'    val {name}: ImageVector by lazy {{ icon("{name}", {args}) }}')
    out.append('}')
    return "\n".join(out) + "\n"


def svg():
    cols = 8
    cell = 72
    rows = (len(ICONS) + cols - 1) // cols
    parts = [f'<svg xmlns="http://www.w3.org/2000/svg" width="{cols * cell}" height="{rows * (cell + 18)}" viewBox="0 0 {cols * cell} {rows * (cell + 18)}">',
             '<rect width="100%" height="100%" fill="#ffffff"/>']
    for i, (name, (desc, paths)) in enumerate(ICONS.items()):
        x = (i % cols) * cell + 12
        y = (i // cols) * (cell + 18) + 6
        parts.append(f'<g transform="translate({x},{y}) scale(2)">')
        parts.append('<rect x="0" y="0" width="24" height="24" fill="#eef2f8"/>')
        for d, kind in paths:
            if kind == SOLID:
                parts.append(f'<path d="{d}" fill="#171c22"/>')
            elif kind == SOFT:
                parts.append(f'<path d="{d}" fill="#171c22" fill-opacity="{SOFT_ALPHA}"/>')
            else:
                parts.append(f'<path d="{d}" fill="none" stroke="#171c22" stroke-width="{STROKE}" stroke-linecap="round" stroke-linejoin="round"/>')
        parts.append('</g>')
        parts.append(f'<text x="{x + 24}" y="{y + 64}" font-family="DejaVu Sans" font-size="10" text-anchor="middle" fill="#434a54">{name}</text>')
    parts.append('</svg>')
    return "\n".join(parts)


if __name__ == "__main__":
    import sys
    import os
    open(sys.argv[1], "w").write(kotlin())
    open(os.path.join(os.path.dirname(os.path.abspath(__file__)), "icons.svg"), "w").write(svg())
