package com.spotify.sdk.android.auth;

import android.os.Bundle;
import android.os.Parcel;
import android.os.Parcelable;

/**
 * Test fixture for the Spotify SDK's AuthorizationRequest as TikTok 48.1.3 carries it, parcelled
 * the way its writeToParcel writes: the client id, response type, redirect and state, the scopes,
 * the show-dialog byte, the campaign and a bundle of custom parameters.
 */
public class AuthorizationRequest implements Parcelable {
    public static final Creator<AuthorizationRequest> CREATOR = new Creator<AuthorizationRequest>() {
        @Override
        public AuthorizationRequest createFromParcel(Parcel parcel) {
            return new AuthorizationRequest(parcel.readString(), parcel.readString(), parcel.readString(),
                    parcel.readString(), parcel.createStringArray(), parcel.readByte() == 1, parcel.readString());
        }

        @Override
        public AuthorizationRequest[] newArray(int size) {
            return new AuthorizationRequest[size];
        }
    };

    public final String mClientId;
    public final String mResponseType;
    public final String mRedirectUri;
    public final String mState;
    public final String[] mScopes;
    public final boolean mShowDialog;
    public final String mCampaign;

    public AuthorizationRequest(String clientId, String responseType, String redirectUri, String state,
                                String[] scopes, boolean showDialog, String campaign) {
        mClientId = clientId;
        mResponseType = responseType;
        mRedirectUri = redirectUri;
        mState = state;
        mScopes = scopes;
        mShowDialog = showDialog;
        mCampaign = campaign;
    }

    @Override
    public int describeContents() {
        return 0;
    }

    @Override
    public void writeToParcel(Parcel parcel, int flags) {
        parcel.writeString(mClientId);
        parcel.writeString(mResponseType);
        parcel.writeString(mRedirectUri);
        parcel.writeString(mState);
        parcel.writeStringArray(mScopes);
        parcel.writeByte(mShowDialog ? (byte) 1 : (byte) 0);
        parcel.writeString(mCampaign);
        parcel.writeBundle(new Bundle());
    }
}
