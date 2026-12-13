package com.ss.android.ugc.profile.business.ur.following.ui.viewholder.assem;

import com.ss.android.ugc.aweme.profile.model.User;

/**
 * Test stand-in for the follow list's account cell, by its real name: the one field it holds
 * whose type carries an account is the row type the list export reads.
 */
public class RelationUserCellAssem {
    /** The cell's row, as TikTok's renamed row class holds the account it binds. */
    public static final class Item {
        public final int type;
        public final User user;

        public Item(User user) {
            this.type = 0;
            this.user = user;
        }
    }

    public Item bound;
    public RelationUserCellAssem next;
    public String label;
}
