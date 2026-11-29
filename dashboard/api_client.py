"""Thin HTTP client for the UPI Fraud Switch backend API."""

import os
import uuid

import requests

TIMEOUT_SECONDS = 5


class ApiError(Exception):
    """Raised when the API cannot be reached or returns a non-2xx response."""


def base_url():
    return os.environ.get("API_BASE_URL", "http://localhost:8080").rstrip("/")


def _error_message(response, url):
    try:
        body = response.json()
        if isinstance(body, dict) and body.get("message"):
            return f"{url} returned {response.status_code}: {body['message']}"
    except ValueError:
        pass
    return f"{url} returned {response.status_code}"


def _get(path, params=None):
    url = f"{base_url()}{path}"
    try:
        response = requests.get(url, params=params, timeout=TIMEOUT_SECONDS)
    except requests.RequestException as exc:
        raise ApiError(f"Cannot reach the API at {url}: {exc}") from exc
    if not response.ok:
        raise ApiError(_error_message(response, url))
    return response.json()


def get_accounts():
    return _get("/api/accounts")


def get_transactions():
    return _get("/api/transactions")


def get_fraud_flags(severity=None):
    params = {"severity": severity} if severity else None
    return _get("/api/fraud-flags", params=params)


def get_transaction_flags(transaction_id):
    return _get(f"/api/transactions/{transaction_id}/flags")


def submit_transfer(from_acc, to_acc, amount):
    # A fresh key per call: retries of the same request are up to the caller.
    url = f"{base_url()}/api/transfers"
    payload = {
        "fromAccountNumber": from_acc,
        "toAccountNumber": to_acc,
        "amount": float(amount),
    }
    try:
        response = requests.post(
            url,
            json=payload,
            headers={"Idempotency-Key": str(uuid.uuid4())},
            timeout=TIMEOUT_SECONDS,
        )
    except requests.RequestException as exc:
        raise ApiError(f"Cannot reach the API at {url}: {exc}") from exc

    try:
        body = response.json()
    except ValueError:
        body = {}

    # Insufficient funds is a normal business outcome the UI displays as a failure.
    if response.status_code == 422:
        return body
    if not response.ok:
        raise ApiError(_error_message(response, url))
    return body
