package cn.fishery.modules.tracking;

import com.fasterxml.jackson.databind.JsonNode;
import org.locationtech.jts.geom.*;
import java.util.*;

public final class Boundaries {
    static final GeometryFactory FACTORY=new GeometryFactory();
    public static Geometry read(JsonNode data,boolean coast){
        if("Feature".equals(data.path("type").asText()))data=data.path("geometry");
        var c=data.path("coordinates");
        Geometry g=switch(data.path("type").asText()){
            case "LineString" -> FACTORY.createLineString(points(c));
            case "Polygon" -> polygon(c);
            case "MultiPolygon" -> {
                Polygon[] parts=new Polygon[c.size()];
                for(int i=0;i<parts.length;i++)parts[i]=polygon(c.get(i));
                yield FACTORY.createMultiPolygon(parts);
            }
            default -> throw new IllegalArgumentException();
        };
        if(g.isEmpty()||!g.isValid()||!g.isSimple()||g.getLength()==0||coast!=(g instanceof LineString))
            throw new IllegalArgumentException();
        return g;
    }
    private static Polygon polygon(JsonNode c){
        if(!c.isArray()||c.isEmpty())throw new IllegalArgumentException();
        LinearRing[] holes=new LinearRing[c.size()-1];
        for(int i=1;i<c.size();i++)holes[i-1]=FACTORY.createLinearRing(points(c.get(i)));
        return FACTORY.createPolygon(FACTORY.createLinearRing(points(c.get(0))),holes);
    }
    private static Coordinate[] points(JsonNode c){
        if(!c.isArray())throw new IllegalArgumentException();
        List<Coordinate> points=new ArrayList<>();
        for(var p:c){
            if(!p.isArray()||p.size()!=2||!p.get(0).isNumber()||!p.get(1).isNumber()
                ||Math.abs(p.get(0).asDouble())>180||Math.abs(p.get(1).asDouble())>90)throw new IllegalArgumentException();
            points.add(new Coordinate(p.get(0).asDouble(),p.get(1).asDouble()));
        }
        return points.toArray(Coordinate[]::new);
    }

    // Local equidistant cylindrical projection centred on the sample (Guangdong teaching area).
    static double metres(Geometry coast,Point sample){
        double scale=Math.PI*6371008.8/180;
        Geometry line=coast.copy();
        line.apply((CoordinateFilter)c->{
            c.x=(c.x-sample.getX())*scale*Math.cos(Math.toRadians(sample.getY()));
            c.y=(c.y-sample.getY())*scale;
        });
        line.geometryChanged();
        return line.distance(FACTORY.createPoint(new Coordinate(0,0)));
    }
}
