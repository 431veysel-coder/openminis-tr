# -*- coding: utf-8 -*-
"""Sanal soğuk cüzdan + kağıt (paper) işlem defteri.

TÜM İŞLEMLER SANALDIR. Gerçek anahtar, gerçek borsa emri, gerçek transfer yoktur.
Bakiye bir "oyun parası" muhasebesidir; amaç tahminlerin ve stratejilerin
gerçek piyasa verisiyle dürüstçe sınanmasıdır.

Dosya: $MINIS_MARKET_HOME/wallet.json  (varsayılan /var/minis/shared/piyasa-cuzdani)
"""
import json
import os
import uuid
from datetime import datetime, timezone

import providers

WALLET_FILE = "wallet.json"


def now_iso():
    return datetime.now(timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ")


def path():
    return os.path.join(providers.state_home(), WALLET_FILE)


def empty_wallet(hot=10000.0, cold=0.0):
    return {
        "version": 1,
        "note": "SANAL cüzdan — yalnızca simülasyon; gerçek varlık/anahtar içermez",
        "created_at": now_iso(),
        "base_currency": "USD",
        "accounts": {"hot": {"cash": round(float(hot), 2)}, "cold": {"cash": round(float(cold), 2)}},
        "fees": {"fee_pct": 0.1, "slippage_pct": 0.05},
        "positions": [],
        "trades": [],
        "transfers": [],
        "equity_history": [],
    }


def load():
    p = path()
    if not os.path.exists(p):
        return None
    with open(p, "r", encoding="utf-8") as f:
        return json.load(f)


def save(w):
    p = path()
    os.makedirs(os.path.dirname(p), exist_ok=True)
    tmp = p + ".tmp"
    with open(tmp, "w", encoding="utf-8") as f:
        json.dump(w, f, ensure_ascii=False, indent=2)
    os.replace(tmp, p)


def require():
    w = load()
    if w is None:
        raise RuntimeError("Sanal cüzdan yok. Önce: minis-market-cli wallet init --hot 10000")
    return w


def init(hot=10000.0, cold=0.0, force=False):
    if os.path.exists(path()) and not force:
        return load(), False
    w = empty_wallet(hot, cold)
    save(w)
    return w, True


def _find_positions(w, symbol, side=None):
    s = symbol.upper()
    return [p for p in w["positions"]
            if p["symbol"].upper() == s and p.get("status") == "open"
            and (side is None or p["side"] == side)]


def _fee_pct(w):
    return float(w.get("fees", {}).get("fee_pct", 0.1)) / 100.0


def _slip_pct(w):
    return float(w.get("fees", {}).get("slippage_pct", 0.05)) / 100.0


def _price_for(symbol, kind, price=None):
    if price is not None:
        return float(price), providers.resolve_kind(symbol, kind)
    q = providers.quote(symbol, kind)
    return float(q["price"]), q.get("kind") or providers.resolve_kind(symbol, kind)


def _add_equity(w, note=""):
    """Pozisyonları son bilinen fiyatla değerle ve geçmişe ekle."""
    pos_val = 0.0
    for p in w["positions"]:
        if p.get("status") != "open":
            continue
        mark = float(p.get("last_price") or p["avg_price"])
        if p["side"] == "long":
            pos_val += p["qty"] * mark
        else:
            pos_val += (p["avg_price"] - mark) * p["qty"]
    equity = w["accounts"]["hot"]["cash"] + w["accounts"]["cold"]["cash"] + pos_val
    w.setdefault("equity_history", []).append({
        "at": now_iso(), "equity": round(equity, 2),
        "hot_cash": round(w["accounts"]["hot"]["cash"], 2),
        "cold_cash": round(w["accounts"]["cold"]["cash"], 2),
        "positions_value": round(pos_val, 2), "note": note,
    })
    w["equity_history"] = w["equity_history"][-500:]
    return equity


def transfer(src, dst, amount):
    w = require()
    if src not in w["accounts"] or dst not in w["accounts"] or src == dst:
        raise RuntimeError("hesap adı hot veya cold olmalı ve farklı olmalı")
    amount = float(amount)
    if amount <= 0:
        raise RuntimeError("tutar pozitif olmalı")
    if w["accounts"][src]["cash"] < amount:
        raise RuntimeError("%s hesabında yeterli sanal bakiye yok (%.2f)" % (src, w["accounts"][src]["cash"]))
    w["accounts"][src]["cash"] = round(w["accounts"][src]["cash"] - amount, 2)
    w["accounts"][dst]["cash"] = round(w["accounts"][dst]["cash"] + amount, 2)
    w["transfers"].append({"at": now_iso(), "from": src, "to": dst, "amount": amount})
    save(w)
    return w


def deposit(account, amount):
    w = require()
    if account not in w["accounts"]:
        raise RuntimeError("hesap adı hot veya cold olmalı")
    amount = float(amount)
    if amount <= 0:
        raise RuntimeError("tutar pozitif olmalı")
    w["accounts"][account]["cash"] = round(w["accounts"][account]["cash"] + amount, 2)
    w["transfers"].append({"at": now_iso(), "from": "sanal-ekleme", "to": account, "amount": amount})
    save(w)
    return w


# ---- kağıt işlemler ---------------------------------------------------------

def paper_buy(symbol, amount=None, qty=None, price=None, kind="auto",
              reason="", confidence=None, stop=None, target=None):
    w = require()
    px, k = _price_for(symbol, kind, price)
    slip = _slip_pct(w)
    fee_pct = _fee_pct(w)
    fill = px * (1 + slip)
    if amount is not None:
        amount = float(amount)
        fee = amount * fee_pct
        q = (amount - fee) / fill
        spend = amount
    elif qty is not None:
        q = float(qty)
        notional = q * fill
        fee = notional * fee_pct
        spend = notional + fee
    else:
        raise RuntimeError("--amount ya da --qty gerekli")
    if q <= 0:
        raise RuntimeError("miktar pozitif hesaplanamadı")
    if w["accounts"]["hot"]["cash"] < spend:
        raise RuntimeError("hot hesabında yeterli sanal bakiye yok (%.2f < %.2f)"
                           % (w["accounts"]["hot"]["cash"], spend))
    w["accounts"]["hot"]["cash"] = round(w["accounts"]["hot"]["cash"] - spend, 2)
    pos_id = uuid.uuid4().hex[:10]
    w["positions"].append({
        "id": pos_id, "symbol": symbol.upper(), "kind": k, "side": "long",
        "qty": q, "avg_price": fill, "opened_at": now_iso(), "status": "open",
        "reason": reason, "confidence": confidence,
        "stop": float(stop) if stop is not None else None,
        "target": float(target) if target is not None else None,
        "last_price": px,
    })
    w["trades"].append({
        "id": uuid.uuid4().hex[:10], "at": now_iso(), "symbol": symbol.upper(),
        "side": "buy", "qty": q, "price": fill, "fee": round(fee, 4),
        "position_id": pos_id, "reason": reason,
    })
    save(w)
    return w, {"position_id": pos_id, "symbol": symbol.upper(), "qty": q,
               "fill_price": fill, "fee": fee, "cash_left": w["accounts"]["hot"]["cash"]}


def paper_short(symbol, amount=None, qty=None, price=None, kind="auto",
                reason="", confidence=None, stop=None, target=None):
    """Basitleştirilmiş sanal açığa satış: teminat bloke edilmez, komisyon kesilir;
    kâr/zarar kapatınca (cover) hesaplanır."""
    w = require()
    px, k = _price_for(symbol, kind, price)
    slip = _slip_pct(w)
    fee_pct = _fee_pct(w)
    fill = px * (1 - slip)
    if amount is not None:
        amount = float(amount)
        q = amount / px
        fee = amount * fee_pct
    elif qty is not None:
        q = float(qty)
        fee = q * fill * fee_pct
    else:
        raise RuntimeError("--amount ya da --qty gerekli")
    if w["accounts"]["hot"]["cash"] < fee:
        raise RuntimeError("hot hesabında komisyon için sanal bakiye yok")
    w["accounts"]["hot"]["cash"] = round(w["accounts"]["hot"]["cash"] - fee, 2)
    pos_id = uuid.uuid4().hex[:10]
    w["positions"].append({
        "id": pos_id, "symbol": symbol.upper(), "kind": k, "side": "short",
        "qty": q, "avg_price": fill, "opened_at": now_iso(), "status": "open",
        "reason": reason, "confidence": confidence,
        "stop": float(stop) if stop is not None else None,
        "target": float(target) if target is not None else None,
        "last_price": px,
    })
    w["trades"].append({
        "id": uuid.uuid4().hex[:10], "at": now_iso(), "symbol": symbol.upper(),
        "side": "short", "qty": q, "price": fill, "fee": round(fee, 4),
        "position_id": pos_id, "reason": reason,
    })
    save(w)
    return w, {"position_id": pos_id, "symbol": symbol.upper(), "qty": q,
               "fill_price": fill, "fee": fee, "cash_left": w["accounts"]["hot"]["cash"]}


def paper_sell(symbol, qty=None, pct=None, all_=False, price=None, kind="auto", reason=""):
    """Uzun pozisyonu kapat (kısmi veya tam)."""
    return _close(symbol, "long", qty, pct, all_, price, kind, reason, cover=False)


def paper_cover(symbol, qty=None, pct=None, all_=False, price=None, kind="auto", reason=""):
    """Açığa satış pozisyonunu kapat."""
    return _close(symbol, "short", qty, pct, all_, price, kind, reason, cover=True)


def _close(symbol, side, qty, pct, all_, price, kind, reason, cover):
    w = require()
    positions = _find_positions(w, symbol, side)
    if not positions:
        raise RuntimeError("%s için açık %s pozisyon yok" % (symbol.upper(), side))
    px, k = _price_for(symbol, kind, price)
    slip = _slip_pct(w)
    fee_pct = _fee_pct(w)
    remaining = None if (all_ or (qty is None and pct is None)) else (float(qty) if qty is not None else None)
    results = []
    for p in positions:
        if remaining is not None and remaining <= 0:
            break
        if remaining is not None:
            q = min(remaining, p["qty"])
        elif pct is not None:
            q = p["qty"] * min(max(float(pct), 0.0), 100.0) / 100.0
        else:
            q = p["qty"]
        if q <= 0:
            continue
        if side == "long":
            fill = px * (1 - slip)
            proceeds = q * fill
            fee = proceeds * fee_pct
            w["accounts"]["hot"]["cash"] = round(w["accounts"]["hot"]["cash"] + proceeds - fee, 2)
            pnl = (fill - p["avg_price"]) * q - fee
        else:
            fill = px * (1 + slip)
            fee = q * fill * fee_pct
            pnl = (p["avg_price"] - fill) * q - fee
            w["accounts"]["hot"]["cash"] = round(w["accounts"]["hot"]["cash"] + pnl, 2)
        p["qty"] = p["qty"] - q
        if p["qty"] <= 1e-12:
            p["qty"] = 0.0
            p["status"] = "closed"
            p["closed_at"] = now_iso()
            p["close_price"] = fill
            p["realized_pnl"] = round(p.get("realized_pnl", 0.0) + pnl, 4)
        else:
            p["realized_pnl"] = round(p.get("realized_pnl", 0.0) + pnl, 4)
        w["trades"].append({
            "id": uuid.uuid4().hex[:10], "at": now_iso(), "symbol": p["symbol"],
            "side": ("sell" if side == "long" else "cover"), "qty": q, "price": fill,
            "fee": round(fee, 4), "position_id": p["id"], "pnl": round(pnl, 4),
            "reason": reason,
        })
        results.append({"position_id": p["id"], "qty": q, "fill_price": fill,
                        "pnl": round(pnl, 4), "fee": round(fee, 4)})
        if remaining is not None:
            remaining -= q
    if not results:
        raise RuntimeError("kapatılacak miktar hesaplanamadı (qty/pct geçersiz)")
    save(w)
    return w, results


def mark(symbol=None, kind="auto"):
    """Açık pozisyonları güncel fiyatla işaretle (mark-to-market)."""
    w = require()
    updated = []
    for p in w["positions"]:
        if p.get("status") != "open":
            continue
        if symbol and p["symbol"].upper() != symbol.upper():
            continue
        try:
            q = providers.quote(p["symbol"], p.get("kind") or kind)
            p["last_price"] = float(q["price"])
            p["last_marked_at"] = now_iso()
            if p["side"] == "long":
                upnl = (p["last_price"] - p["avg_price"]) * p["qty"]
            else:
                upnl = (p["avg_price"] - p["last_price"]) * p["qty"]
            p["unrealized_pnl"] = round(upnl, 4)
            p["unrealized_pct"] = round((upnl / (p["avg_price"] * p["qty"]) * 100)
                                        if p["avg_price"] * p["qty"] else 0.0, 2)
            updated.append({"symbol": p["symbol"], "side": p["side"], "price": p["last_price"],
                            "unrealized_pnl": p["unrealized_pnl"], "unrealized_pct": p["unrealized_pct"]})
        except Exception as e:
            updated.append({"symbol": p["symbol"], "error": str(e)})
    equity = _add_equity(w, "mark")
    save(w)
    return w, updated, equity


def status(mark_prices=False):
    w = require()
    if mark_prices:
        w, updated, equity = mark()
    else:
        pos_val = 0.0
        for p in w["positions"]:
            if p.get("status") != "open":
                continue
            m = float(p.get("last_price") or p["avg_price"])
            pos_val += p["qty"] * m if p["side"] == "long" else (p["avg_price"] - m) * p["qty"]
        equity = w["accounts"]["hot"]["cash"] + w["accounts"]["cold"]["cash"] + pos_val
    open_pos = [p for p in w["positions"] if p.get("status") == "open"]
    realized = sum(t.get("pnl", 0.0) for t in w["trades"] if "pnl" in t)
    fees = sum(t.get("fee", 0.0) for t in w["trades"])
    return {
        "hot_cash": w["accounts"]["hot"]["cash"],
        "cold_cash": w["accounts"]["cold"]["cash"],
        "equity": round(equity, 2),
        "open_positions": open_pos,
        "realized_pnl": round(realized, 2),
        "fees_paid": round(fees, 4),
        "trades_count": len(w["trades"]),
    }


def history(limit=20):
    w = require()
    return w["trades"][-limit:]


def equity_curve(limit=200):
    w = require()
    return w.get("equity_history", [])[-limit:]
