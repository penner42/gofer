package handler

import (
	"encoding/json"
	"errors"
	"io"
	"log"
	"net/http"

	"github.com/cristianadrielbraun/gofer/internal/auth"
	"github.com/cristianadrielbraun/gofer/internal/views"
)

const (
	passwordChangePath             = "/settings/security/password"
	passwordChangePasskeyPath      = "/settings/security/password/passkey"
	passwordChangeFormMaximumBytes = 8 << 10
	passwordChangeFailureMessage   = "Unable to change the password right now. Please try again."
	passwordChangeMismatchMessage  = "The new password fields do not match."
	passwordChangeSuccessPath      = "/settings/security?password_changed=1"
)

func (h *Handler) handleChangePassword(w http.ResponseWriter, r *http.Request) {
	r.Body = http.MaxBytesReader(w, r.Body, passwordChangeFormMaximumBytes)
	if err := r.ParseForm(); err != nil {
		h.renderPasswordChangeError(w, r, http.StatusBadRequest, "Unable to read the password form. Please try again.")
		return
	}
	newPassword := r.PostFormValue("new_password")
	if newPassword != r.PostFormValue("confirm_password") {
		h.renderPasswordChangeError(w, r, http.StatusBadRequest, passwordChangeMismatchMessage)
		return
	}

	result, err := h.auth.ChangePassword(r.Context(), auth.PasswordChangeOptions{
		SessionToken:    auth.GetSessionToken(r),
		CurrentPassword: r.PostFormValue("current_password"),
		NewPassword:     newPassword,
		UserAgent:       r.UserAgent(),
	})
	if err != nil {
		switch {
		case isPasswordChangeInputError(err):
			h.renderPasswordChangeError(w, r, http.StatusBadRequest, err.Error())
		case errors.Is(err, auth.ErrSessionNotActive):
			auth.ClearSessionCookie(w, h.auth.Config().SecureCookies)
			http.Redirect(w, r, "/login", http.StatusSeeOther)
		case errors.Is(err, auth.ErrRecentStepUpRequired):
			http.Redirect(w, r, "/settings/security?verification_required=1", http.StatusSeeOther)
		default:
			log.Printf("change local password: %v", err)
			h.renderPasswordChangeError(w, r, http.StatusInternalServerError, passwordChangeFailureMessage)
		}
		return
	}
	if result == nil || result.Session == nil {
		log.Printf("change local password returned no rotated session")
		h.renderPasswordChangeError(w, r, http.StatusInternalServerError, passwordChangeFailureMessage)
		return
	}

	auth.SetSessionCookie(w, result.Session.Token, h.auth.Config().SecureCookies)
	http.Redirect(w, r, passwordChangeSuccessPath, http.StatusSeeOther)
}

func (h *Handler) handleChangePasswordWithPasskey(w http.ResponseWriter, r *http.Request) {
	r.Body = http.MaxBytesReader(w, r.Body, passkeyAssertionMaximumBytes+passwordChangeFormMaximumBytes)
	var form struct {
		NewPassword     string          `json:"new_password"`
		ConfirmPassword string          `json:"confirm_password"`
		Assertion       json.RawMessage `json:"assertion"`
	}
	body, err := io.ReadAll(r.Body)
	if err != nil || json.Unmarshal(body, &form) != nil {
		writePasskeyJSONErrorFor(w, r, http.StatusBadRequest, "Unable to read the password form. Please try again.")
		return
	}
	if form.NewPassword != form.ConfirmPassword {
		writePasskeyJSONErrorFor(w, r, http.StatusBadRequest, passwordChangeMismatchMessage)
		return
	}

	result, err := h.auth.ChangePassword(r.Context(), auth.PasswordChangeOptions{
		SessionToken: auth.GetSessionToken(r),
		NewPassword:  form.NewPassword,
		UserAgent:    r.UserAgent(),
		Passkey: &auth.PasswordChangePasskeyConfirmation{
			ChallengeToken: auth.GetSecurityChallengeToken(r),
			Origin:         h.auth.Config().BaseURL,
			ResponseJSON:   form.Assertion,
			Source:         loginSource(r),
		},
	})
	if err != nil {
		if isPasswordChangeInputError(err) {
			auth.ClearSecurityChallengeCookie(w, h.auth.Config().SecureCookies)
			writePasskeyJSONErrorFor(w, r, http.StatusBadRequest, err.Error())
		} else if errors.Is(err, auth.ErrRecentStepUpRequired) {
			auth.ClearSecurityChallengeCookie(w, h.auth.Config().SecureCookies)
			writePasskeyJSONErrorFor(w, r, http.StatusForbidden, "Verify this session before changing the password.")
		} else if !h.writeSecurityPasskeyStepUpError(w, r, err) {
			log.Printf("change local password with passkey: %v", err)
			writePasskeyJSONErrorFor(w, r, http.StatusInternalServerError, passwordChangeFailureMessage)
		}
		return
	}
	if result == nil || result.Session == nil {
		log.Printf("change local password with passkey returned no rotated session")
		writePasskeyJSONErrorFor(w, r, http.StatusInternalServerError, passwordChangeFailureMessage)
		return
	}

	auth.ClearSecurityChallengeCookie(w, h.auth.Config().SecureCookies)
	auth.SetSessionCookie(w, result.Session.Token, h.auth.Config().SecureCookies)
	w.Header().Set("Cache-Control", "no-store")
	w.Header().Set("Content-Type", "application/json")
	_ = json.NewEncoder(w).Encode(map[string]string{"redirect": passwordChangeSuccessPath})
}

func isPasswordChangeInputError(err error) bool {
	return errors.Is(err, auth.ErrCurrentPasswordInvalid) ||
		errors.Is(err, auth.ErrPasswordUnchanged) ||
		errors.Is(err, auth.ErrPasswordInvalid) ||
		errors.Is(err, auth.ErrPasswordTooShort) ||
		errors.Is(err, auth.ErrPasswordTooLong) ||
		errors.Is(err, auth.ErrPasswordCommon)
}

func (h *Handler) renderPasswordChangeError(w http.ResponseWriter, r *http.Request, status int, message string) {
	h.renderPasswordSecurityTab(w, r, status, &views.PasswordSecurityData{
		HasPassword:    true,
		Message:        message,
		MessageIsError: true,
		CSRFToken:      auth.CSRFToken(r.Context(), http.MethodPost, passwordChangePath),
	})
}
