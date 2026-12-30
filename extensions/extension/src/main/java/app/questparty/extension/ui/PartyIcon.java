package app.questparty.extension.ui;

import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.drawable.Drawable;

/** Two people. Drawn in code, so that the patch adds no resources to the app. */
final class PartyIcon extends Drawable {
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path back = new Path();
    private final Path front = new Path();

    PartyIcon(int color) {
        paint.setColor(color);
        // Coordinates of a 24 x 24 grid.
        back.addCircle(16.5f, 8f, 2.75f, Path.Direction.CW);
        back.moveTo(16f, 12.5f);
        back.cubicTo(19.5f, 12.5f, 22f, 14.5f, 22f, 17f);
        back.lineTo(22f, 18.5f);
        back.lineTo(17.5f, 18.5f);
        back.cubicTo(17.5f, 16f, 17.2f, 14.2f, 16f, 12.5f);
        back.close();
        front.addCircle(8.75f, 7.5f, 3.5f, Path.Direction.CW);
        front.moveTo(2f, 18.5f);
        front.cubicTo(2f, 14.8f, 5f, 12.75f, 8.75f, 12.75f);
        front.cubicTo(12.5f, 12.75f, 15.5f, 14.8f, 15.5f, 18.5f);
        front.close();
    }

    @Override
    public void draw(Canvas canvas) {
        canvas.save();
        canvas.translate(getBounds().left, getBounds().top);
        canvas.scale(getBounds().width() / 24f, getBounds().height() / 24f);
        canvas.drawPath(back, paint);
        canvas.drawPath(front, paint);
        canvas.restore();
    }

    @Override
    public void setAlpha(int alpha) {
        paint.setAlpha(alpha);
    }

    @Override
    public void setColorFilter(ColorFilter filter) {
        paint.setColorFilter(filter);
    }

    @Override
    public int getOpacity() {
        return PixelFormat.TRANSLUCENT;
    }
}
