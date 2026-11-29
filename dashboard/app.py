"""Streamlit dashboard for the UPI Fraud Switch."""

import pandas as pd
import streamlit as st

import api_client
from api_client import ApiError

CACHE_TTL_SECONDS = 5


@st.cache_data(ttl=CACHE_TTL_SECONDS)
def load_accounts():
    return api_client.get_accounts()


@st.cache_data(ttl=CACHE_TTL_SECONDS)
def load_transactions():
    return api_client.get_transactions()


@st.cache_data(ttl=CACHE_TTL_SECONDS)
def load_fraud_flags():
    return api_client.get_fraud_flags()


def format_amount(value):
    try:
        return f"{float(value):,.2f}"
    except (TypeError, ValueError):
        return value


def transactions_frame(transactions):
    rows = [
        {
            "time": t.get("createdAt"),
            "from": t.get("fromAccountNumber"),
            "to": t.get("toAccountNumber"),
            "amount": format_amount(t.get("amount")),
            "status": t.get("status"),
            "failure reason": t.get("failureReason") or "",
        }
        for t in transactions
    ]
    return pd.DataFrame(
        rows, columns=["time", "from", "to", "amount", "status", "failure reason"]
    )


SEVERITY_BADGES = {"HIGH": "🔴 HIGH", "MEDIUM": "🟠 MEDIUM", "LOW": "🟡 LOW"}


def flags_frame(flags):
    rows = [
        {
            "time": f.get("createdAt"),
            "severity": SEVERITY_BADGES.get(f.get("severity"), f.get("severity")),
            "rule": f.get("ruleCode"),
            "reason": f.get("reason"),
            "from": f.get("fromAccountNumber"),
            "to": f.get("toAccountNumber"),
            "amount": format_amount(f.get("amount")),
        }
        for f in flags
    ]
    return pd.DataFrame(
        rows,
        columns=["time", "severity", "rule", "reason", "from", "to", "amount"],
    )


def accounts_frame(accounts):
    rows = [
        {
            "account": a.get("accountNumber"),
            "holder": a.get("holderName"),
            "balance": format_amount(a.get("balance")),
            "currency": a.get("currency"),
            "status": a.get("status"),
        }
        for a in accounts
    ]
    return pd.DataFrame(
        rows, columns=["account", "holder", "balance", "currency", "status"]
    )


def clear_caches():
    load_accounts.clear()
    load_transactions.clear()
    load_fraud_flags.clear()


st.set_page_config(page_title="UPI Fraud Switch Dashboard", layout="wide")
st.title("UPI Fraud Switch Dashboard")

try:
    accounts = load_accounts()
    transactions = load_transactions()
    flags = load_fraud_flags()
except ApiError:
    st.error(
        f"Cannot reach the API at {api_client.base_url()}. Is the backend running?"
    )
    st.stop()

with st.sidebar:
    st.header("Controls")
    if st.button("Refresh", use_container_width=True):
        clear_caches()
        st.rerun()
    st.caption(f"API: {api_client.base_url()}")

transactions = sorted(
    transactions, key=lambda t: t.get("createdAt") or "", reverse=True
)
completed = sum(1 for t in transactions if t.get("status") == "COMPLETED")
failed = sum(1 for t in transactions if t.get("status") == "FAILED")

metric_cols = st.columns(4)
metric_cols[0].metric("Total transactions", len(transactions))
metric_cols[1].metric("Completed", completed)
metric_cols[2].metric("Failed", failed)
metric_cols[3].metric("Fraud flags", len(flags))

tab_tx, tab_flags, tab_accounts, tab_transfer = st.tabs(
    ["Transactions", "Fraud Flags", "Accounts", "Send test transfer"]
)

with tab_tx:
    status_filter = st.radio(
        "Status", ["All", "COMPLETED", "FAILED"], horizontal=True
    )
    if not transactions:
        st.info("No transactions yet. Send a test transfer to get started.")
    else:
        rows = [
            t
            for t in transactions
            if status_filter == "All" or t.get("status") == status_filter
        ]
        if not rows:
            st.info(f"No {status_filter} transactions in the recent list.")
        else:
            st.dataframe(transactions_frame(rows), use_container_width=True, hide_index=True)

with tab_flags:
    severity_filter = st.radio(
        "Severity", ["All", "HIGH", "MEDIUM", "LOW"], horizontal=True
    )
    if not flags:
        st.info("No fraud flags yet. Nothing suspicious has been detected.")
    else:
        rows = [
            f
            for f in flags
            if severity_filter == "All" or f.get("severity") == severity_filter
        ]
        if not rows:
            st.info(f"No {severity_filter} severity flags in the recent list.")
        else:
            st.dataframe(flags_frame(rows), use_container_width=True, hide_index=True)
            rule_counts = (
                pd.Series([f.get("ruleCode") for f in rows], name="rule")
                .value_counts()
                .rename_axis("rule")
                .to_frame("count")
            )
            st.caption("Flag counts per rule")
            st.bar_chart(rule_counts)

with tab_accounts:
    if not accounts:
        st.info("No accounts found.")
    else:
        st.dataframe(accounts_frame(accounts), use_container_width=True, hide_index=True)

with tab_transfer:
    account_numbers = [a.get("accountNumber") for a in accounts]
    if len(account_numbers) < 2:
        st.info("At least two accounts are needed to send a transfer.")
    else:
        with st.form("transfer_form"):
            from_acc = st.selectbox("From account", account_numbers)
            to_acc = st.selectbox("To account", account_numbers, index=1)
            amount = st.number_input("Amount", min_value=0.01, value=100.00, step=0.01)
            st.caption(
                "Amounts of 50000 or more trigger a HIGH_AMOUNT fraud flag (advisory only)."
            )
            submitted = st.form_submit_button("Send transfer")

        if submitted:
            try:
                result = api_client.submit_transfer(from_acc, to_acc, amount)
            except ApiError as exc:
                st.error(f"Transfer request failed: {exc}")
            else:
                if result.get("status") == "COMPLETED":
                    st.success(
                        f"Transfer completed: {format_amount(amount)} "
                        f"{result.get('fromAccountNumber')} -> "
                        f"{result.get('toAccountNumber')} "
                        f"(id {result.get('transactionId')})"
                    )
                else:
                    st.error(
                        "Transfer failed: "
                        f"{result.get('failureReason') or 'unknown reason'}"
                    )
                clear_caches()
                st.rerun()
