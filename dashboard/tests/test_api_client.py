from unittest.mock import MagicMock, patch

import pytest
import requests

import api_client
from api_client import ApiError


def mock_response(status_code=200, json_body=None, json_error=False):
    response = MagicMock()
    response.status_code = status_code
    response.ok = 200 <= status_code < 300
    if json_error:
        response.json.side_effect = ValueError("no json")
    else:
        response.json.return_value = json_body
    return response


def test_base_url_default_and_override(monkeypatch):
    monkeypatch.delenv("API_BASE_URL", raising=False)
    assert api_client.base_url() == "http://localhost:8080"
    monkeypatch.setenv("API_BASE_URL", "http://api.example:9000/")
    assert api_client.base_url() == "http://api.example:9000"


def test_get_accounts_parses_response(monkeypatch):
    monkeypatch.delenv("API_BASE_URL", raising=False)
    accounts = [{"accountNumber": "ACC1001", "balance": 1000.00}]
    with patch("api_client.requests.get", return_value=mock_response(json_body=accounts)) as get:
        assert api_client.get_accounts() == accounts
    get.assert_called_once_with(
        "http://localhost:8080/api/accounts", params=None, timeout=5
    )


def test_get_fraud_flags_passes_severity(monkeypatch):
    monkeypatch.delenv("API_BASE_URL", raising=False)
    flags = [{"severity": "HIGH"}]
    with patch("api_client.requests.get", return_value=mock_response(json_body=flags)) as get:
        assert api_client.get_fraud_flags("HIGH") == flags
    _, kwargs = get.call_args
    assert kwargs["params"] == {"severity": "HIGH"}


def test_get_fraud_flags_without_severity(monkeypatch):
    monkeypatch.delenv("API_BASE_URL", raising=False)
    with patch("api_client.requests.get", return_value=mock_response(json_body=[])) as get:
        assert api_client.get_fraud_flags() == []
    _, kwargs = get.call_args
    assert kwargs["params"] is None


def test_get_transaction_flags_uses_transaction_path(monkeypatch):
    monkeypatch.delenv("API_BASE_URL", raising=False)
    with patch("api_client.requests.get", return_value=mock_response(json_body=[])) as get:
        api_client.get_transaction_flags("abc-123")
    args, _ = get.call_args
    assert args[0] == "http://localhost:8080/api/transactions/abc-123/flags"


def test_connection_error_raises_api_error(monkeypatch):
    monkeypatch.delenv("API_BASE_URL", raising=False)
    with patch(
        "api_client.requests.get",
        side_effect=requests.ConnectionError("connection refused"),
    ):
        with pytest.raises(ApiError) as exc_info:
            api_client.get_accounts()
    assert "http://localhost:8080/api/accounts" in str(exc_info.value)
    assert "connection refused" in str(exc_info.value)


def test_non_2xx_raises_api_error_with_api_message(monkeypatch):
    monkeypatch.delenv("API_BASE_URL", raising=False)
    body = {"error": "Not Found", "message": "Account not found"}
    with patch("api_client.requests.get", return_value=mock_response(404, body)):
        with pytest.raises(ApiError) as exc_info:
            api_client.get_transactions()
    assert "404" in str(exc_info.value)
    assert "Account not found" in str(exc_info.value)


def test_non_2xx_without_json_body_still_raises(monkeypatch):
    monkeypatch.delenv("API_BASE_URL", raising=False)
    with patch(
        "api_client.requests.get", return_value=mock_response(500, json_error=True)
    ):
        with pytest.raises(ApiError) as exc_info:
            api_client.get_accounts()
    assert "500" in str(exc_info.value)


def test_submit_transfer_sends_idempotency_key_and_body(monkeypatch):
    monkeypatch.delenv("API_BASE_URL", raising=False)
    result = {"transactionId": "t1", "status": "COMPLETED"}
    with patch(
        "api_client.requests.post", return_value=mock_response(201, result)
    ) as post:
        assert api_client.submit_transfer("ACC1001", "ACC1002", 500) == result
    _, kwargs = post.call_args
    assert kwargs["json"] == {
        "fromAccountNumber": "ACC1001",
        "toAccountNumber": "ACC1002",
        "amount": 500.0,
    }
    assert kwargs["headers"]["Idempotency-Key"]
    assert kwargs["timeout"] == 5


def test_submit_transfer_returns_body_on_422(monkeypatch):
    monkeypatch.delenv("API_BASE_URL", raising=False)
    body = {"status": "FAILED", "failureReason": "INSUFFICIENT_FUNDS"}
    with patch("api_client.requests.post", return_value=mock_response(422, body)):
        assert api_client.submit_transfer("ACC1001", "ACC1002", 999999) == body


def test_submit_transfer_non_422_error_raises(monkeypatch):
    monkeypatch.delenv("API_BASE_URL", raising=False)
    body = {"error": "Conflict", "message": "Idempotency-Key was already used"}
    with patch("api_client.requests.post", return_value=mock_response(409, body)):
        with pytest.raises(ApiError) as exc_info:
            api_client.submit_transfer("ACC1001", "ACC1002", 10)
    assert "Idempotency-Key was already used" in str(exc_info.value)


def test_submit_transfer_connection_error_raises(monkeypatch):
    monkeypatch.delenv("API_BASE_URL", raising=False)
    with patch(
        "api_client.requests.post",
        side_effect=requests.Timeout("timed out"),
    ):
        with pytest.raises(ApiError):
            api_client.submit_transfer("ACC1001", "ACC1002", 10)


def test_two_submit_calls_generate_different_keys(monkeypatch):
    monkeypatch.delenv("API_BASE_URL", raising=False)
    with patch("api_client.requests.post", return_value=mock_response(201, {})) as post:
        api_client.submit_transfer("ACC1001", "ACC1002", 1)
        api_client.submit_transfer("ACC1001", "ACC1002", 1)
    keys = [call.kwargs["headers"]["Idempotency-Key"] for call in post.call_args_list]
    assert len(keys) == 2
    assert keys[0] != keys[1]


SECRET_TOKEN = "ya29.secret-token-value"


def test_get_sends_bearer_token_when_env_set(monkeypatch):
    monkeypatch.delenv("API_BASE_URL", raising=False)
    monkeypatch.setenv("API_BEARER_TOKEN", SECRET_TOKEN)
    with patch("api_client.requests.get", return_value=mock_response(json_body=[])) as get:
        api_client.get_accounts()
    _, kwargs = get.call_args
    assert kwargs["headers"] == {"Authorization": f"Bearer {SECRET_TOKEN}"}


def test_post_sends_bearer_token_when_env_set(monkeypatch):
    monkeypatch.delenv("API_BASE_URL", raising=False)
    monkeypatch.setenv("API_BEARER_TOKEN", SECRET_TOKEN)
    with patch("api_client.requests.post", return_value=mock_response(201, {})) as post:
        api_client.submit_transfer("ACC1001", "ACC1002", 10)
    _, kwargs = post.call_args
    assert kwargs["headers"]["Authorization"] == f"Bearer {SECRET_TOKEN}"
    assert kwargs["headers"]["Idempotency-Key"]


def test_no_authorization_header_when_env_not_set(monkeypatch):
    monkeypatch.delenv("API_BASE_URL", raising=False)
    monkeypatch.delenv("API_BEARER_TOKEN", raising=False)
    with patch("api_client.requests.get", return_value=mock_response(json_body=[])) as get:
        api_client.get_accounts()
    with patch(
        "api_client.requests.post", return_value=mock_response(201, {})
    ) as post:
        api_client.submit_transfer("ACC1001", "ACC1002", 10)
    _, get_kwargs = get.call_args
    _, post_kwargs = post.call_args
    assert "headers" not in get_kwargs
    assert "Authorization" not in post_kwargs["headers"]


def test_blank_token_is_ignored(monkeypatch):
    monkeypatch.delenv("API_BASE_URL", raising=False)
    monkeypatch.setenv("API_BEARER_TOKEN", "")
    with patch("api_client.requests.get", return_value=mock_response(json_body=[])) as get:
        api_client.get_accounts()
    _, kwargs = get.call_args
    assert "headers" not in kwargs


def test_token_is_read_at_call_time(monkeypatch):
    monkeypatch.delenv("API_BASE_URL", raising=False)
    monkeypatch.setenv("API_BEARER_TOKEN", "first-token")
    with patch("api_client.requests.get", return_value=mock_response(json_body=[])) as get:
        api_client.get_accounts()
        monkeypatch.setenv("API_BEARER_TOKEN", "second-token")
        api_client.get_accounts()
    first_headers = get.call_args_list[0].kwargs["headers"]
    second_headers = get.call_args_list[1].kwargs["headers"]
    assert first_headers == {"Authorization": "Bearer first-token"}
    assert second_headers == {"Authorization": "Bearer second-token"}


@pytest.mark.parametrize("status_code", [401, 403])
def test_rejected_token_produces_helpful_message(monkeypatch, status_code):
    monkeypatch.delenv("API_BASE_URL", raising=False)
    monkeypatch.setenv("API_BEARER_TOKEN", SECRET_TOKEN)
    with patch("api_client.requests.get", return_value=mock_response(status_code, {})):
        with pytest.raises(ApiError) as exc_info:
            api_client.get_accounts()
    message = str(exc_info.value)
    assert "401/403" in message
    assert "API_BEARER_TOKEN" in message
    assert "gcloud auth print-identity-token" in message


def test_token_never_leaks_in_get_error(monkeypatch):
    monkeypatch.delenv("API_BASE_URL", raising=False)
    monkeypatch.setenv("API_BEARER_TOKEN", SECRET_TOKEN)
    with patch("api_client.requests.get", return_value=mock_response(403, {})):
        with pytest.raises(ApiError) as exc_info:
            api_client.get_accounts()
    assert SECRET_TOKEN not in str(exc_info.value)


def test_token_never_leaks_in_post_error(monkeypatch):
    monkeypatch.delenv("API_BASE_URL", raising=False)
    monkeypatch.setenv("API_BEARER_TOKEN", SECRET_TOKEN)
    with patch("api_client.requests.post", return_value=mock_response(403, {})):
        with pytest.raises(ApiError) as exc_info:
            api_client.submit_transfer("ACC1001", "ACC1002", 10)
    message = str(exc_info.value)
    assert SECRET_TOKEN not in message
    assert "401/403" in message
