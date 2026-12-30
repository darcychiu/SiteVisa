import io
import os
from datetime import datetime
from decimal import Decimal, ROUND_HALF_UP
from typing import Any

from docx import Document
from docx.oxml import OxmlElement, parse_xml
from docx.oxml.ns import nsdecls, qn
from docx.shared import Cm, Pt, RGBColor
from docx.enum.table import WD_TABLE_ALIGNMENT, WD_ALIGN_VERTICAL
from docx.enum.text import WD_ALIGN_PARAGRAPH

CORE_PHOTO_TYPES = ["铣刨前", "铣刨后", "处置"]

DEFAULT_UNITS = {
    "路面裂缝": "m",
    "车辙": "m",
    "伸缩缝损坏": "m",
    "梁板/墩台裂缝": "m",
    "桥面护栏损坏": "m",
    "边沟/排水沟破损": "m",
    "路肩/路缘石损坏": "m",
    "波形护栏损坏": "m",
    "支座病害": "个",
    "泄水孔/排水管堵塞损坏": "处",
    "交通标志/轮廓标损坏": "处",
    "防眩板/隔离栅损坏": "处",
}

DEFAULT_LABELS = {
    "路面裂缝": "裂缝长度",
    "梁板/墩台裂缝": "裂缝长度",
    "车辙": "长度",
    "伸缩缝损坏": "长度",
    "桥面护栏损坏": "长度",
    "边沟/排水沟破损": "长度",
    "路肩/路缘石损坏": "长度",
    "波形护栏损坏": "长度",
    "支座病害": "数量",
    "泄水孔/排水管堵塞损坏": "数量",
    "交通标志/轮廓标损坏": "数量",
    "防眩板/隔离栅损坏": "数量",
}


def unit_of(disease: str, specs: dict[str, Any]) -> str:
    spec = specs.get(disease)
    if isinstance(spec, dict) and str(spec.get("unit", "")).strip():
        return str(spec["unit"]).strip()
    return DEFAULT_UNITS.get(disease, "㎡")


def label_of(disease: str, specs: dict[str, Any]) -> str:
    spec = specs.get(disease)
    if isinstance(spec, dict) and str(spec.get("label", "")).strip():
        return str(spec["label"]).strip()
    if disease in DEFAULT_LABELS:
        return DEFAULT_LABELS[disease]
    if disease in {
        "坑槽", "龟裂/网裂", "沉陷", "拥包/推移", "松散/麻面", "泛油",
        "修补损坏", "桥头跳车", "路面唧浆", "桥面铺装破损", "混凝土破损/露筋",
        "边坡滑塌/水毁", "挡土墙/护面墙病害", "标线磨损/缺失", "声屏障损坏",
    }:
        return "面积"
    return "工程量"


def parse_chainage(raw: str) -> Decimal | None:
    s = (raw or "").strip().upper().replace(" ", "")
    if s.startswith("K"):
        s = s[1:]
    if not s:
        return None
    try:
        if "+" in s:
            parts = s.split("+")
            if len(parts) != 2 or not parts[0] or not parts[1]:
                return None
            m = Decimal(parts[1])
            if m < 0 or m >= 1000:
                return None
            val = Decimal(parts[0]) * 1000 + m
        else:
            val = Decimal(s)
        return val if val >= 0 else None
    except Exception:
        return None


def fmt_chainage(raw: str) -> str:
    if not (raw or "").strip():
        return "（未录入桩号）"
    meters = parse_chainage(raw)
    if meters is None:
        return raw
    km = int(meters // 1000)
    rest = format(meters - Decimal(km) * 1000, "f")
    if "." in rest:
        int_part, frac = rest.split(".", 1)
        frac = "." + frac.rstrip("0") if frac.rstrip("0") else ""
    else:
        int_part, frac = rest, ""
    return f"K{km}+{int_part.zfill(3)}{frac}"


def fmt_num(val: float) -> str:
    d = Decimal(str(val)).quantize(Decimal("0.001"), rounding=ROUND_HALF_UP).normalize()
    s = format(d, "f")
    return s.rstrip("0").rstrip(".") if "." in s else s


def fmt_time(ms: int | float | None) -> str:
    if not ms:
        return ""
    return datetime.fromtimestamp(float(ms) / 1000.0).strftime("%Y-%m-%d %H:%M")


def fmt_date_cn() -> str:
    return datetime.now().strftime("%Y年%m月%d日")


def total_quantity(records: list[dict[str, Any]]) -> float | None:
    vals = []
    for r in records:
        q = str(r.get("quantity", "")).strip()
        if not q:
            continue
        try:
            vals.append(float(q))
        except ValueError:
            pass
    return sum(vals) if vals else None


def _set_run_font(run, size_pt: float, bold: bool = False, color: str | None = None):
    run.bold = bold
    run.font.size = Pt(size_pt)
    run.font.name = "Times New Roman"
    rpr = run._element.get_or_add_rPr()
    rfonts = rpr.find(qn("w:rFonts"))
    if rfonts is None:
        rfonts = OxmlElement("w:rFonts")
        rpr.insert(0, rfonts)
    rfonts.set(qn("w:ascii"), "Times New Roman")
    rfonts.set(qn("w:hAnsi"), "Times New Roman")
    rfonts.set(qn("w:eastAsia"), "宋体")
    rfonts.set(qn("w:cs"), "Times New Roman")
    if color:
        run.font.color.rgb = RGBColor.from_string(color)


def _add_para(container, text: str = "", size_pt: float = 10.5, bold: bool = False,
              align: str | None = None, before_pt: float = 0, after_pt: float = 2,
              keep_next: bool = False, color: str | None = None):
    p = container.add_paragraph()
    pf = p.paragraph_format
    pf.space_before = Pt(before_pt)
    pf.space_after = Pt(after_pt)
    pf.keep_with_next = keep_next
    if align == "center":
        p.alignment = WD_ALIGN_PARAGRAPH.CENTER
    if text:
        r = p.add_run(text)
        _set_run_font(r, size_pt, bold=bold, color=color)
    return p


def _shade(cell, fill_hex: str):
    tc_pr = cell._tc.get_or_add_tcPr()
    shd = parse_xml(f'<w:shd {nsdecls("w")} w:fill="{fill_hex}"/>')
    tc_pr.append(shd)


def _table_borders(tbl):
    tbl_pr = tbl._tbl.tblPr
    borders = parse_xml(
        f'<w:tblBorders {nsdecls("w")}>'
        '<w:top w:val="single" w:sz="4" w:space="0" w:color="000000"/>'
        '<w:left w:val="single" w:sz="4" w:space="0" w:color="000000"/>'
        '<w:bottom w:val="single" w:sz="4" w:space="0" w:color="000000"/>'
        '<w:right w:val="single" w:sz="4" w:space="0" w:color="000000"/>'
        '<w:insideH w:val="single" w:sz="4" w:space="0" w:color="000000"/>'
        '<w:insideV w:val="single" w:sz="4" w:space="0" w:color="000000"/>'
        '</w:tblBorders>'
    )
    tbl_pr.append(borders)
    layout = parse_xml(f'<w:tblLayout {nsdecls("w")} w:type="fixed"/>')
    tbl_pr.append(layout)


def _set_cell_text(cell, text: str, size_pt: float = 10.5, bold: bool = False,
                   align: str | None = None, shade: str | None = None,
                   v_align: str = "center", color: str | None = None):
    cell.vertical_alignment = WD_ALIGN_VERTICAL.TOP if v_align == "top" else WD_ALIGN_VERTICAL.CENTER
    p = cell.paragraphs[0]
    p.paragraph_format.space_before = Pt(0)
    p.paragraph_format.space_after = Pt(1)
    if align == "center":
        p.alignment = WD_ALIGN_PARAGRAPH.CENTER
    if text:
        r = p.add_run(text)
        _set_run_font(r, size_pt, bold=bold, color=color)
    if shade:
        _shade(cell, shade)


def _set_widths(tbl, widths_cm: list[float]):
    tbl.autofit = False
    tbl.alignment = WD_TABLE_ALIGNMENT.CENTER
    for row in tbl.rows:
        for idx, w in enumerate(widths_cm):
            row.cells[idx].width = Cm(w)


def _cn_num(n: int) -> str:
    m = {1: "一", 2: "二", 3: "三", 4: "四", 5: "五", 6: "六", 7: "七", 8: "八", 9: "九", 10: "十"}
    return m.get(n, str(n))


def build_docx(
    project: dict[str, Any],
    section: dict[str, Any],
    visa_type: str,
    groups: list[tuple[str, list[dict[str, Any]]]],
    photo_dir: str,
    known_photo_types: list[str],
    disease_specs: dict[str, Any],
) -> bytes:
    doc = Document()
    sec = doc.sections[0]
    sec.page_width = Cm(21.0)
    sec.page_height = Cm(29.7)
    sec.top_margin = Cm(2.0)
    sec.bottom_margin = Cm(2.0)
    sec.left_margin = Cm(2.0)
    sec.right_margin = Cm(2.0)

    s_dir = str(section.get("direction", "") or "").strip()
    s_km = str(section.get("startKm", "") or "").strip()
    e_km = str(section.get("endKm", "") or "").strip()
    km_part = f"K{s_km}~K{e_km}" if (s_km and e_km) else (f"K{s_km}" if s_km else (f"K{e_km}" if e_km else ""))
    sec_title = f"{s_dir}{km_part}" or str(section.get("remark", "") or "").strip() or "未命名段落"
    sec_remark = str(section.get("remark", "") or "").strip()
    sec_full = sec_title + (f"（{sec_remark}）" if sec_remark else "")

    def append_info_table(rows: list[tuple[str, str]]):
        t = doc.add_table(rows=len(rows), cols=2)
        _table_borders(t)
        for idx, (k, v) in enumerate(rows):
            _set_cell_text(t.rows[idx].cells[0], k, bold=True, align="center", shade="F2F2F2")
            _set_cell_text(t.rows[idx].cells[1], v)
        _set_widths(t, [3.5, 13.5])
        _add_para(doc, "", after_pt=0)

    def append_disease_summary(disease: str, recs: list[dict[str, Any]]):
        unit = unit_of(disease, disease_specs)
        qlbl = label_of(disease, disease_specs)
        total = total_quantity(recs)
        headers = ["序号", "线路方向", "里程桩号", f"{qlbl}({unit})", "处置方式", "照片(前/后/处)", "备注"]
        widths = [1.4, 1.9, 3.5, 2.3, 2.7, 2.4, 2.8]
        extra_row = 1 if total is not None else 0
        t = doc.add_table(rows=1 + len(recs) + extra_row, cols=7)
        _table_borders(t)
        tr_pr = t.rows[0]._tr.get_or_add_trPr()
        tr_pr.append(parse_xml(f'<w:tblHeader {nsdecls("w")}/>'))
        for j, h in enumerate(headers):
            _set_cell_text(t.rows[0].cells[j], h, size_pt=9, bold=True, align="center", shade="D9E2F3")
        for i, r in enumerate(recs):
            photos = [p for p in r.get("photos", []) if not p.get("deletedAt")]
            core_cnt = "/".join(str(sum(1 for p in photos if p.get("type") == pt)) for pt in CORE_PHOTO_TYPES)
            extra = sum(1 for p in photos if p.get("type") not in CORE_PHOTO_TYPES)
            p_str = f"{core_cnt} (+{extra})" if extra > 0 else core_cnt
            vals = [
                str(i + 1),
                str(r.get("direction", "")),
                fmt_chainage(str(r.get("chainage", ""))),
                str(r.get("quantity", "")),
                str(r.get("method", "")),
                p_str,
                str(r.get("remark", "")),
            ]
            for j, v in enumerate(vals):
                _set_cell_text(t.rows[i + 1].cells[j], v, size_pt=9, align=None if j == 6 else "center")
        if total is not None:
            last = t.rows[-1]
            c_label = last.cells[0].merge(last.cells[2])
            _set_cell_text(c_label, "合　计", size_pt=9, bold=True, align="center", shade="F2F2F2")
            _set_cell_text(last.cells[3], fmt_num(total), size_pt=9, bold=True, align="center", shade="F2F2F2")
            c_tail = last.cells[4].merge(last.cells[6])
            _set_cell_text(c_tail, "", size_pt=9, shade="F2F2F2")
        for r_idx, row in enumerate(t.rows):
            if extra_row and r_idx == len(t.rows) - 1:
                row.cells[0].width = Cm(sum(widths[:3]))
                row.cells[3].width = Cm(widths[3])
                row.cells[4].width = Cm(sum(widths[4:]))
            else:
                for j, w in enumerate(widths):
                    row.cells[j].width = Cm(w)
        t.autofit = False
        t.alignment = WD_TABLE_ALIGNMENT.CENTER
        _add_para(doc, "", after_pt=0)

    def append_record_details(disease: str, recs: list[dict[str, Any]]):
        unit = unit_of(disease, disease_specs)
        qlbl = label_of(disease, disease_specs)
        for i, r in enumerate(recs):
            extras = [disease]
            q = str(r.get("quantity", "")).strip()
            if q:
                extras.append(f"{qlbl} {q} {unit}")
            m = str(r.get("method", "")).strip()
            if m:
                extras.append(m)
            p = _add_para(doc, "", before_pt=10, after_pt=4, keep_next=True)
            loc_str = " ".join(x for x in [str(r.get("direction", "")).strip(), fmt_chainage(str(r.get("chainage", ""))), str(r.get("part", "")).strip()] if x)
            r1 = p.add_run(f"{i + 1}. {loc_str}")
            _set_run_font(r1, 11, bold=True)
            r2 = p.add_run(f"　（{'，'.join(extras)}）")
            _set_run_font(r2, 10, bold=False)

            photos = [ph for ph in r.get("photos", []) if not ph.get("deletedAt")]
            present = list(dict.fromkeys(str(ph.get("type", "")) for ph in photos))
            cols_ordered = list(dict.fromkeys(
                CORE_PHOTO_TYPES + [t for t in known_photo_types if t in present] + present
            ))
            chunks = [cols_ordered[k:k + 3] for k in range(0, len(cols_ordered), 3)]
            t = doc.add_table(rows=len(chunks) * 2, cols=3)
            _table_borders(t)
            for c_idx, chunk in enumerate(chunks):
                hdr_row = t.rows[c_idx * 2]
                img_row = t.rows[c_idx * 2 + 1]
                for j in range(3):
                    lbl = f"{chunk[j]}照片" if j < len(chunk) else ""
                    _set_cell_text(hdr_row.cells[j], lbl, size_pt=9, bold=True, align="center", shade="D9E2F3")
                    cell = img_row.cells[j]
                    cell.vertical_alignment = WD_ALIGN_VERTICAL.TOP
                    if j >= len(chunk):
                        _set_cell_text(cell, "")
                        continue
                    plist = [ph for ph in photos if ph.get("type") == chunk[j]]
                    if not plist:
                        _set_cell_text(cell, "（无）", size_pt=9, align="center", v_align="top", color="999999")
                        continue
                    first_para = True
                    for ph in plist:
                        fpath = os.path.join(photo_dir, f"{ph['id']}.jpg")
                        para = cell.paragraphs[0] if first_para else cell.add_paragraph()
                        first_para = False
                        para.alignment = WD_ALIGN_PARAGRAPH.CENTER
                        para.paragraph_format.space_before = Pt(0)
                        para.paragraph_format.space_after = Pt(0)
                        if os.path.exists(fpath) and os.path.getsize(fpath) > 0:
                            try:
                                para.add_run().add_picture(fpath, width=Cm(5.2))
                                tp = cell.add_paragraph()
                                tp.alignment = WD_ALIGN_PARAGRAPH.CENTER
                                tp.paragraph_format.space_before = Pt(0)
                                tp.paragraph_format.space_after = Pt(4)
                                shooter = str(ph.get("uploadedBy") or "").strip()
                                cap_txt = f"拍摄：{shooter} · {fmt_time(ph.get('takenAt'))}" if shooter else fmt_time(ph.get("takenAt"))
                                tr = tp.add_run(cap_txt)
                                _set_run_font(tr, 7.5, color="666666")
                            except Exception:
                                tr = para.add_run("（照片损坏）")
                                _set_run_font(tr, 9, color="C00000")
                        else:
                            tr = para.add_run("（照片尚未上传）")
                            _set_run_font(tr, 9, color="C00000")
            _set_widths(t, [5.66, 5.67, 5.67])
            _add_para(doc, "", after_pt=0)
            rem = str(r.get("remark", "") or "").strip()
            if rem:
                _add_para(doc, f"备注：{rem}", size_pt=9, before_pt=2, after_pt=3)

    if len(groups) == 1:
        disease, recs = groups[0]
        unit = unit_of(disease, disease_specs)
        qlbl = label_of(disease, disease_specs)
        total = total_quantity(recs)
        _add_para(doc, "现场签证记录", size_pt=18, bold=True, align="center", after_pt=6)
        _add_para(doc, f"{visa_type} —— {disease}", size_pt=14, bold=True, align="center", after_pt=12)
        info_rows = [
            ("项目名称", str(project.get("name", ""))),
            ("签证类型", visa_type),
            ("段　　落", sec_full),
            ("病害类型", disease),
            ("记录条数", f"{len(recs)} 条"),
        ]
        if total is not None:
            info_rows.append((f"合计{qlbl}", f"{fmt_num(total)} {unit}"))
        info_rows.append(("生成日期", fmt_date_cn()))
        append_info_table(info_rows)
        _add_para(doc, "一、汇总表", size_pt=12, bold=True, before_pt=12, after_pt=6, keep_next=True)
        append_disease_summary(disease, recs)
        _add_para(doc, "二、记录明细", size_pt=12, bold=True, before_pt=12, after_pt=6, keep_next=True)
        append_record_details(disease, recs)
    else:
        total_cnt = sum(len(r) for _, r in groups)
        _add_para(doc, "现场签证记录", size_pt=18, bold=True, align="center", after_pt=6)
        _add_para(doc, f"{visa_type} —— 病害汇总", size_pt=14, bold=True, align="center", after_pt=12)
        info_rows = [
            ("项目名称", str(project.get("name", ""))),
            ("签证类型", visa_type),
            ("段　　落", sec_full),
            ("汇总病害", "、".join(f"{d}({len(rs)}条)" for d, rs in groups)),
            ("总记录数", f"{total_cnt} 条"),
            ("生成日期", fmt_date_cn()),
        ]
        append_info_table(info_rows)
        _add_para(doc, "一、病害数量汇总表", size_pt=12, bold=True, before_pt=12, after_pt=6, keep_next=True)
        ov = doc.add_table(rows=2 + len(groups), cols=4)
        _table_borders(ov)
        for j, h in enumerate(["序号", "病害类型", "记录条数", "合计工程量"]):
            _set_cell_text(ov.rows[0].cells[j], h, size_pt=9, bold=True, align="center", shade="D9E2F3")
        for idx, (dis, recs) in enumerate(groups):
            t_q = total_quantity(recs)
            q_str = f"{fmt_num(t_q)} {unit_of(dis, disease_specs)}" if t_q is not None else "—"
            for j, v in enumerate([str(idx + 1), dis, str(len(recs)), q_str]):
                _set_cell_text(ov.rows[idx + 1].cells[j], v, size_pt=9, align="center")
        last = ov.rows[-1]
        c_sum = last.cells[0].merge(last.cells[1])
        _set_cell_text(c_sum, "合　计", size_pt=9, bold=True, align="center", shade="F2F2F2")
        _set_cell_text(last.cells[2], str(total_cnt), size_pt=9, bold=True, align="center", shade="F2F2F2")
        _set_cell_text(last.cells[3], "—", size_pt=9, align="center", shade="F2F2F2")
        ov_w = [1.6, 5.0, 3.2, 7.2]
        for r_idx, row in enumerate(ov.rows):
            if r_idx == len(ov.rows) - 1:
                row.cells[0].width = Cm(ov_w[0] + ov_w[1])
                row.cells[2].width = Cm(ov_w[2])
                row.cells[3].width = Cm(ov_w[3])
            else:
                for j, w in enumerate(ov_w):
                    row.cells[j].width = Cm(w)
        ov.autofit = False
        ov.alignment = WD_TABLE_ALIGNMENT.CENTER
        _add_para(doc, "", after_pt=0)

        _add_para(doc, "二、分项明细", size_pt=12, bold=True, before_pt=12, after_pt=6, keep_next=True)
        for idx, (dis, recs) in enumerate(groups):
            _add_para(doc, f"（{_cn_num(idx + 1)}）{dis}（共 {len(recs)} 条）", size_pt=11, bold=True, before_pt=10, after_pt=5, keep_next=True)
            append_disease_summary(dis, recs)
            append_record_details(dis, recs)

    # ---------- 三、签认 ----------
    _add_para(doc, "三、签认", size_pt=12, bold=True, before_pt=16, after_pt=6, keep_next=True)
    sign_t = doc.add_table(rows=2, cols=3)
    _table_borders(sign_t)
    for j, h in enumerate(["施工单位", "监理单位", "建设单位"]):
        _set_cell_text(sign_t.rows[0].cells[j], h, bold=True, align="center", shade="F2F2F2")
        c = sign_t.rows[1].cells[j]
        c.vertical_alignment = WD_ALIGN_VERTICAL.TOP
        p1 = c.paragraphs[0]
        p1.paragraph_format.space_after = Pt(28)
        r1 = p1.add_run("签字：")
        _set_run_font(r1, 10.5)
        p2 = c.add_paragraph()
        r2 = p2.add_run("日期：　　年　　月　　日")
        _set_run_font(r2, 10.5)
    tr_pr = sign_t.rows[1]._tr.get_or_add_trPr()
    tr_pr.append(parse_xml(f'<w:trHeight {nsdecls("w")} w:val="1600"/>'))
    _set_widths(sign_t, [5.66, 5.67, 5.67])

    buf = io.BytesIO()
    doc.save(buf)
    return buf.getvalue()


def _fmt_process_chainage(start_raw: str, end_raw: str) -> str:
    s = str(start_raw or "").strip()
    e = str(end_raw or "").strip()
    fs = fmt_chainage(s) if s else ""
    fe = fmt_chainage(e) if e else ""
    if fs and fe and fs != fe:
        return f"{fs} ~ {fe}"
    return fs or fe or "—"


def build_process_docx(
    project: dict[str, Any],
    groups: list[tuple[str, list[dict[str, Any]]]],
    photo_dir: str,
    known_photo_types: list[str],
    hide_empty_photo_cols: bool = False,
) -> bytes:
    doc = Document()
    sec = doc.sections[0]
    sec.page_width = Cm(21.0)
    sec.page_height = Cm(29.7)
    sec.top_margin = Cm(2.0)
    sec.bottom_margin = Cm(2.0)
    sec.left_margin = Cm(2.0)
    sec.right_margin = Cm(2.0)

    def append_info_table(rows: list[tuple[str, str]]):
        t = doc.add_table(rows=len(rows), cols=2)
        _table_borders(t)
        for idx, (k, v) in enumerate(rows):
            _set_cell_text(t.rows[idx].cells[0], k, bold=True, align="center", shade="F2F2F2")
            _set_cell_text(t.rows[idx].cells[1], v)
        _set_widths(t, [4.2, 12.8])
        _add_para(doc, "", after_pt=0)

    def append_process_summary(proc_name: str, recs: list[dict[str, Any]]):
        t = doc.add_table(rows=1 + len(recs), cols=6)
        _table_borders(t)
        headers = ["序号", "方向", "起止桩号", "施工日期", "照片数", "备注"]
        for j, h in enumerate(headers):
            _set_cell_text(t.rows[0].cells[j], h, size_pt=9, bold=True, align="center", shade="D9E2F3")
        for idx, r in enumerate(recs):
            ph_cnt = len(r.get("photos") or [])
            vals = [
                str(idx + 1),
                str(r.get("direction", "")),
                _fmt_process_chainage(r.get("startChainage", ""), r.get("endChainage", "")),
                str(r.get("workDate", "") or fmt_time(r.get("createdAt"))[:10]),
                f"{ph_cnt} 张",
                str(r.get("remark", "") or ""),
            ]
            for j, v in enumerate(vals):
                _set_cell_text(t.rows[idx + 1].cells[j], v, size_pt=9, align="left" if j == 5 else "center")
        _set_widths(t, [1.3, 1.6, 4.6, 2.8, 1.8, 4.9])
        _add_para(doc, "", after_pt=0)

    def append_process_details(proc_name: str, recs: list[dict[str, Any]]):
        core_types = ["施工前", "施工中", "施工后"]
        for idx, r in enumerate(recs):
            loc = _fmt_process_chainage(r.get("startChainage", ""), r.get("endChainage", ""))
            part = str(r.get("part", "") or "").strip()
            wdate = str(r.get("workDate", "") or fmt_time(r.get("createdAt"))[:10])
            head_loc = " ".join(x for x in [str(r.get("direction", "")).strip(), loc, part] if x)
            title = f"{idx + 1}. {head_loc}    {proc_name}    施工日期：{wdate}"
            _add_para(doc, title, size_pt=10.5, bold=True, before_pt=10, after_pt=4, keep_next=True)
            photos = r.get("photos") or []
            present = list(dict.fromkeys(ph.get("type", "") for ph in photos if ph.get("type")))
            if hide_empty_photo_cols:
                cols_ordered = list(dict.fromkeys(
                    [t for t in known_photo_types if t in present] + present
                ))
            else:
                cols_ordered = list(dict.fromkeys(
                    core_types + [t for t in known_photo_types if t in present] + present
                ))
            if not cols_ordered:
                _add_para(doc, "（暂无照片）", size_pt=9, before_pt=2, after_pt=4, color="999999")
                rem = str(r.get("remark", "") or "").strip()
                if rem:
                    _add_para(doc, f"备注：{rem}", size_pt=9, before_pt=2, after_pt=3)
                continue
            chunks = [cols_ordered[k:k + 3] for k in range(0, len(cols_ordered), 3)]
            t = doc.add_table(rows=len(chunks) * 2, cols=3)
            _table_borders(t)
            for c_idx, chunk in enumerate(chunks):
                hdr_row = t.rows[c_idx * 2]
                img_row = t.rows[c_idx * 2 + 1]
                for j in range(3):
                    lbl = f"{chunk[j]}照片" if j < len(chunk) else ""
                    _set_cell_text(hdr_row.cells[j], lbl, size_pt=9, bold=True, align="center", shade="D9E2F3")
                    cell = img_row.cells[j]
                    cell.vertical_alignment = WD_ALIGN_VERTICAL.TOP
                    if j >= len(chunk):
                        _set_cell_text(cell, "")
                        continue
                    plist = [ph for ph in photos if ph.get("type") == chunk[j]]
                    if not plist:
                        _set_cell_text(cell, "（无）", size_pt=9, align="center", v_align="top", color="999999")
                        continue
                    first_para = True
                    for ph in plist:
                        fpath = os.path.join(photo_dir, f"{ph['id']}.jpg")
                        para = cell.paragraphs[0] if first_para else cell.add_paragraph()
                        first_para = False
                        para.alignment = WD_ALIGN_PARAGRAPH.CENTER
                        para.paragraph_format.space_before = Pt(0)
                        para.paragraph_format.space_after = Pt(0)
                        if os.path.exists(fpath) and os.path.getsize(fpath) > 0:
                            try:
                                para.add_run().add_picture(fpath, width=Cm(5.2))
                                tp = cell.add_paragraph()
                                tp.alignment = WD_ALIGN_PARAGRAPH.CENTER
                                tp.paragraph_format.space_before = Pt(0)
                                tp.paragraph_format.space_after = Pt(4)
                                shooter = str(ph.get("uploadedBy") or "").strip()
                                cap_txt = f"拍摄：{shooter} · {fmt_time(ph.get('takenAt'))}" if shooter else fmt_time(ph.get("takenAt"))
                                tr = tp.add_run(cap_txt)
                                _set_run_font(tr, 7.5, color="666666")
                            except Exception:
                                tr = para.add_run("（照片损坏）")
                                _set_run_font(tr, 9, color="C00000")
                        else:
                            tr = para.add_run("（照片尚未上传）")
                            _set_run_font(tr, 9, color="C00000")
            _set_widths(t, [5.66, 5.67, 5.67])
            _add_para(doc, "", after_pt=0)
            rem = str(r.get("remark", "") or "").strip()
            if rem:
                _add_para(doc, f"备注：{rem}", size_pt=9, before_pt=2, after_pt=3)

    if len(groups) == 1:
        proc_name, recs = groups[0]
        _add_para(doc, "现场工序照片记录", size_pt=18, bold=True, align="center", after_pt=6)
        _add_para(doc, proc_name, size_pt=14, bold=True, align="center", after_pt=12)
        append_info_table([
            ("项目名称", str(project.get("name", ""))),
            ("工序名称", proc_name),
            ("记录条数", f"{len(recs)} 条"),
            ("生成日期", fmt_date_cn()),
        ])
        _add_para(doc, "一、工序记录汇总表", size_pt=12, bold=True, before_pt=12, after_pt=6, keep_next=True)
        append_process_summary(proc_name, recs)
        _add_para(doc, "二、照片明细", size_pt=12, bold=True, before_pt=12, after_pt=6, keep_next=True)
        append_process_details(proc_name, recs)
    else:
        total_cnt = sum(len(r) for _, r in groups)
        _add_para(doc, "现场工序照片记录", size_pt=18, bold=True, align="center", after_pt=6)
        _add_para(doc, "工序照片汇总", size_pt=14, bold=True, align="center", after_pt=12)
        append_info_table([
            ("项目名称", str(project.get("name", ""))),
            ("汇总工序", "、".join(f"{p}({len(rs)}条)" for p, rs in groups)),
            ("总记录数", f"{total_cnt} 条"),
            ("生成日期", fmt_date_cn()),
        ])
        _add_para(doc, "一、工序数量汇总表", size_pt=12, bold=True, before_pt=12, after_pt=6, keep_next=True)
        ov = doc.add_table(rows=2 + len(groups), cols=4)
        _table_borders(ov)
        for j, h in enumerate(["序号", "工序名称", "记录条数", "照片总数"]):
            _set_cell_text(ov.rows[0].cells[j], h, size_pt=9, bold=True, align="center", shade="D9E2F3")
        total_photos = 0
        for idx, (proc_name, recs) in enumerate(groups):
            p_cnt = sum(len(r.get("photos") or []) for r in recs)
            total_photos += p_cnt
            for j, v in enumerate([str(idx + 1), proc_name, str(len(recs)), f"{p_cnt} 张"]):
                _set_cell_text(ov.rows[idx + 1].cells[j], v, size_pt=9, align="center")
        last = ov.rows[-1]
        c_sum = last.cells[0].merge(last.cells[1])
        _set_cell_text(c_sum, "合　计", size_pt=9, bold=True, align="center", shade="F2F2F2")
        _set_cell_text(last.cells[2], str(total_cnt), size_pt=9, bold=True, align="center", shade="F2F2F2")
        _set_cell_text(last.cells[3], f"{total_photos} 张", size_pt=9, bold=True, align="center", shade="F2F2F2")
        _set_widths(ov, [1.6, 7.6, 3.8, 4.0])
        _add_para(doc, "", after_pt=0)

        _add_para(doc, "二、分项明细", size_pt=12, bold=True, before_pt=12, after_pt=6, keep_next=True)
        for idx, (proc_name, recs) in enumerate(groups):
            _add_para(doc, f"（{_cn_num(idx + 1)}）{proc_name}（共 {len(recs)} 条）", size_pt=11, bold=True, before_pt=10, after_pt=5, keep_next=True)
            append_process_summary(proc_name, recs)
            append_process_details(proc_name, recs)

    _add_para(doc, "三、签认", size_pt=12, bold=True, before_pt=16, after_pt=6, keep_next=True)
    sign_t = doc.add_table(rows=2, cols=3)
    _table_borders(sign_t)
    for j, h in enumerate(["施工单位", "监理单位", "建设单位"]):
        _set_cell_text(sign_t.rows[0].cells[j], h, bold=True, align="center", shade="F2F2F2")
        c = sign_t.rows[1].cells[j]
        c.vertical_alignment = WD_ALIGN_VERTICAL.TOP
        p1 = c.paragraphs[0]
        p1.paragraph_format.space_after = Pt(28)
        r1 = p1.add_run("签字：")
        _set_run_font(r1, 10.5)
        p2 = c.add_paragraph()
        r2 = p2.add_run("日期：　　年　　月　　日")
        _set_run_font(r2, 10.5)
    tr_pr = sign_t.rows[1]._tr.get_or_add_trPr()
    tr_pr.append(parse_xml(f'<w:trHeight {nsdecls("w")} w:val="1600"/>'))
    _set_widths(sign_t, [5.66, 5.67, 5.67])

    buf = io.BytesIO()
    doc.save(buf)
    return buf.getvalue()
